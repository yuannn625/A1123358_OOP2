package client;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.swing.SwingUtilities;

import shared.Command;
import shared.Message;
import shared.Task;

/**
 * 【設計模式二：Observer Pattern】【Subject】
 *
 * 負責 GUI 與 Task Server 之間的非同步 TCP 通訊。
 *
 * <p>本類別管理 Socket、物件串流、命令請求、任務清單 revision 及 Observer。
 * 所有網路 I/O 均在背景執行緒執行，所有 {@link TaskEventListener} 回呼則安排在
 * Swing Event Dispatch Thread（EDT）執行。</p>
 */
public final class NetworkClient {
    private static final int CONNECT_TIMEOUT_MILLIS = timeoutProperty(
            "taskmanager.client.connectTimeoutMillis", 5_000);
    private static final int HANDSHAKE_TIMEOUT_MILLIS = timeoutProperty(
            "taskmanager.client.handshakeTimeoutMillis", 5_000);
    private static final int LOGIN_TIMEOUT_MILLIS = timeoutProperty(
            "taskmanager.client.loginTimeoutMillis", 5_000);
    private static final int INITIAL_SYNC_TIMEOUT_MILLIS = timeoutProperty(
            "taskmanager.client.initialSyncTimeoutMillis", 5_000);
    private static final int REQUEST_TIMEOUT_MILLIS = timeoutProperty(
            "taskmanager.client.requestTimeoutMillis", 10_000);
    private static final int DISCONNECT_GRACE_MILLIS = timeoutProperty(
            "taskmanager.client.disconnectGraceMillis", 750);

    private static final long MAX_FILTER_DEPTH = 24L;
    private static final long MAX_FILTER_ARRAY_LENGTH = 10_000L;
    private static final int MAX_TASKS_PER_SNAPSHOT = 10_000;
    private static final int MAX_EXPIRED_REQUEST_IDS = 2_048;
    private static final long EXPIRED_REQUEST_TTL_NANOS =
            TimeUnit.MINUTES.toNanos(10L);

    private static final ScheduledExecutorService TIMEOUT_EXECUTOR = createTimeoutExecutor();

    private final Object stateLock = new Object();
    private final CopyOnWriteArrayList<TaskEventListener> listeners =
            new CopyOnWriteArrayList<TaskEventListener>();
    private final AtomicLong generationCounter = new AtomicLong(0L);

    private volatile ConnectionState state = ConnectionState.DISCONNECTED;
    private volatile Session currentSession;

    /** 建立尚未連線的 NetworkClient。 */
    public NetworkClient() {
        // 所有連線資源都在 connect() 時才建立。
    }

    /**
     * 在背景執行緒建立連線、登入並取得初始完整任務清單。
     *
     * <p>本方法只提交連線工作，不等待 Server 回應。只有登入及初始同步皆成功後，
     * {@link #isConnected()} 才會回傳 {@code true}，並觸發
     * {@link TaskEventListener#onConnectionChanged(boolean)}。</p>
     *
     * @param host Server IP 或主機名稱
     * @param port Server Port，範圍為 1～65535
     * @param username 使用者自行輸入的中英文姓名
     * @throws IllegalArgumentException host、port 或 username 不合法時
     * @throws IllegalStateException Client 正在連線、已連線或正在中斷時
     */
    public void connect(String host, int port, String username) {
        final String normalizedHost = requireNonBlank(host, "host");
        final String normalizedUsername = requireNonBlank(username, "username");
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("port 必須介於 1 與 65535 之間");
        }

        final Session session;
        synchronized (stateLock) {
            if (state != ConnectionState.DISCONNECTED) {
                throw new IllegalStateException("Client 正在連線、已連線或正在中斷");
            }
            long generation = generationCounter.incrementAndGet();
            session = new Session(generation, normalizedHost, port, normalizedUsername);
            currentSession = session;
            state = ConnectionState.CONNECTING;
        }

        try {
            session.sender.execute(new Runnable() {
                @Override
                public void run() {
                    openSession(session);
                }
            });
        } catch (RejectedExecutionException exception) {
            terminateSession(session, false, "無法啟動連線工作。", exception);
        }
    }

    /**
     * 非同步結束目前連線。
     *
     * <p>若物件輸出串流已建立，會在背景最佳努力傳送 LOGOUT；本方法不等待
     * Server 回應，也不會在 Swing EDT 等待背景執行緒結束。重複呼叫安全且不做事。</p>
     */
    public void disconnect() {
        final Session session;
        synchronized (stateLock) {
            session = currentSession;
            if (session == null || state == ConnectionState.DISCONNECTED) {
                return;
            }
            state = ConnectionState.DISCONNECTING;
            session.intentionalClose.set(true);
        }

        try {
            session.sender.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (!session.closed.get() && session.output != null) {
                            writeCommand(session, Command.logout());
                        }
                    } catch (IOException ignored) {
                        // 主動離線期間的 LOGOUT 是最佳努力，不顯示成非預期錯誤。
                    } finally {
                        terminateSession(session, true, null, null);
                    }
                }
            });
        } catch (RejectedExecutionException exception) {
            TIMEOUT_EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    terminateSession(session, true, null, null);
                }
            });
        }

        TIMEOUT_EXECUTOR.schedule(new Runnable() {
            @Override
            public void run() {
                terminateSession(session, true, null, null);
            }
        }, DISCONNECT_GRACE_MILLIS, TimeUnit.MILLISECONDS);
    }

    /**
     * 查詢 Client 是否完成登入及初始任務同步。
     *
     * @return 目前可進行任務操作時為 {@code true}
     */
    public boolean isConnected() {
        Session session = currentSession;
        Socket socket = session == null ? null : session.socket;
        return state == ConnectionState.CONNECTED
                && session != null
                && !session.closed.get()
                && socket != null
                && socket.isConnected()
                && !socket.isClosed();
    }

    /**
     * 非同步請求最新完整任務清單。
     *
     * @return GET_TASKS 命令的 requestId；不代表 Server 已完成處理
     * @throws IllegalStateException 尚未完成登入及初始同步時
     */
    public String requestTasks() {
        return submitConnectedCommand(Command.getTasks());
    }

    /**
     * 非同步傳送新增任務命令。
     *
     * @param task version 為 0 的任務草稿
     * @return ADD_TASK 命令的 requestId；不代表 Server 已完成處理
     * @throws IllegalArgumentException task 不是合法草稿時
     * @throws IllegalStateException 尚未完成登入及初始同步時
     */
    public String addTask(Task task) {
        return submitConnectedCommand(Command.addTask(task));
    }

    /**
     * 非同步傳送修改任務命令。
     *
     * <p>傳入 Task 必須保留使用者開啟編輯畫面時的原始 version；Client 不會自行
     * 增加正式任務版本。</p>
     *
     * @param task 具有正式 ID 與原始 version 的任務內容
     * @return UPDATE_TASK 命令的 requestId；不代表 Server 已完成處理
     * @throws IllegalArgumentException task 不符合 UPDATE_TASK 規格時
     * @throws IllegalStateException 尚未完成登入及初始同步時
     */
    public String updateTask(Task task) {
        return submitConnectedCommand(Command.updateTask(task));
    }

    /**
     * 非同步傳送刪除任務命令。
     *
     * @param taskId 要刪除的正式任務 ID
     * @param expectedVersion 使用者所持有的原始任務版本
     * @return DELETE_TASK 命令的 requestId；不代表 Server 已完成處理
     * @throws IllegalArgumentException ID 或版本不合法時
     * @throws IllegalStateException 尚未完成登入及初始同步時
     */
    public String deleteTask(String taskId, int expectedVersion) {
        return submitConnectedCommand(Command.deleteTask(taskId, expectedVersion));
    }

    /**
     * 註冊 Observer；相同實例不會重複加入。
     *
     * @param listener 要註冊的事件監聽者
     * @throws IllegalArgumentException listener 為 {@code null} 時
     */
    public void addListener(TaskEventListener listener) {
        // 【設計模式二：Observer Pattern】【Register】
        if (listener == null) {
            throw new IllegalArgumentException("listener 不可為 null");
        }
        listeners.addIfAbsent(listener);
    }

    /**
     * 移除 Observer。未註冊或傳入 {@code null} 時不做任何事。
     *
     * @param listener 要移除的事件監聽者
     */
    public void removeListener(TaskEventListener listener) {
        // 【設計模式二：Observer Pattern】【Unregister】
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void openSession(Session session) {
        try {
            Socket socket = new Socket();
            session.socket = socket;
            socket.connect(
                    new InetSocketAddress(session.host, session.port),
                    CONNECT_TIMEOUT_MILLIS);
            ensureSetupStillActive(session);

            socket.setKeepAlive(true);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MILLIS);

            ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
            session.output = output;
            output.flush();
            ensureSetupStillActive(session);

            ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
            input.setObjectInputFilter(NetworkClient::filterIncomingObject);
            session.input = input;
            socket.setSoTimeout(0);
            ensureSetupStillActive(session);

            if (!transitionStateIfCurrent(
                    session,
                    ConnectionState.CONNECTING,
                    ConnectionState.AUTHENTICATING)) {
                terminateSession(session, true, null, null);
                return;
            }
            startReceiver(session);

            Command login = Command.login(session.username);
            registerPending(session, login, false, LOGIN_TIMEOUT_MILLIS);
            writeCommand(session, login);
        } catch (SocketTimeoutException exception) {
            terminateSession(session, false, "連線或物件串流建立逾時。", exception);
        } catch (IOException exception) {
            if (session.intentionalClose.get()) {
                terminateSession(session, true, null, null);
            } else {
                terminateSession(session, false, "無法連線至 Server：" + safeMessage(exception), exception);
            }
        } catch (RuntimeException exception) {
            terminateSession(session, false, "建立連線時發生錯誤：" + safeMessage(exception), exception);
        }
    }

    private void ensureSetupStillActive(Session session) throws SocketException {
        if (!isCurrentSession(session)
                || session.closed.get()
                || session.intentionalClose.get()) {
            throw new SocketException("連線程序已取消");
        }
    }

    private void startReceiver(final Session session) {
        Thread receiver = new Thread(new Runnable() {
            @Override
            public void run() {
                receiveLoop(session);
            }
        }, "NetworkClient-receiver-" + session.generation);
        receiver.setDaemon(true);
        session.receiverThread = receiver;
        receiver.start();
    }

    private void receiveLoop(Session session) {
        try {
            while (!session.closed.get() && isCurrentSession(session)) {
                Object received = session.input.readObject();
                if (!(received instanceof Message)) {
                    throw new InvalidObjectException("Server 傳送的物件不是 Message");
                }
                Message message = (Message) received;
                validateMessage(message);
                if (!session.intentionalClose.get()) {
                    handleMessage(session, message);
                }
            }
        } catch (EOFException exception) {
            handleReceiveFailure(session, "Server 已關閉連線。", exception);
        } catch (SocketException exception) {
            handleReceiveFailure(session, "Socket 連線已中斷：" + safeMessage(exception), exception);
        } catch (ClassNotFoundException exception) {
            handleReceiveFailure(session, "收到無法識別的序列化類別。", exception);
        } catch (IOException exception) {
            handleReceiveFailure(session, "接收 Server 資料失敗：" + safeMessage(exception), exception);
        } catch (RuntimeException exception) {
            handleReceiveFailure(session, "收到不符合通訊協定的資料：" + safeMessage(exception), exception);
        }
    }

    private void handleReceiveFailure(Session session, String message, Exception cause) {
        if (session.intentionalClose.get() || session.closed.get() || !isCurrentSession(session)) {
            terminateSession(session, true, null, null);
        } else {
            terminateSession(session, false, message, cause);
        }
    }

    private void handleMessage(Session session, Message message) {
        switch (message.getType()) {
            case LOGIN_SUCCESS:
                handleLoginSuccess(session, message);
                break;
            case SUCCESS:
                handleSuccess(session, message);
                break;
            case ERROR:
                handleErrorResponse(session, message);
                break;
            case TASK_LIST:
                handleTaskList(session, message);
                break;
            case TASK_UPDATED:
                handleTaskUpdated(session, message);
                break;
            case VERSION_CONFLICT:
                handleVersionConflict(session, message);
                break;
            default:
                throw new IllegalArgumentException("不支援的 Message Type");
        }
    }

    private void handleLoginSuccess(Session session, Message message) {
        PendingRequest pending = takePending(session, message.getRequestId());
        if (pending == null) {
            return;
        }
        requirePendingType(pending, Command.Type.LOGIN, message.getType());
        if (!transitionStateIfCurrent(
                session,
                ConnectionState.AUTHENTICATING,
                ConnectionState.INITIAL_SYNC)) {
            return;
        }

        fireCommandResult(session, message);

        Command getTasks = Command.getTasks();
        session.initialTasksRequestId = getTasks.getRequestId();
        registerPending(session, getTasks, true, INITIAL_SYNC_TIMEOUT_MILLIS);
        enqueueRegisteredCommand(session, getTasks, false);
    }

    private void handleSuccess(Session session, Message message) {
        PendingRequest pending = takePending(session, message.getRequestId());
        if (pending == null) {
            return;
        }
        if (pending.type != Command.Type.ADD_TASK
                && pending.type != Command.Type.UPDATE_TASK
                && pending.type != Command.Type.DELETE_TASK) {
            throw new IllegalArgumentException("SUCCESS 對應到不合法的命令類型");
        }
        fireCommandResult(session, message);
    }

    private void handleErrorResponse(Session session, Message message) {
        PendingRequest pending = takePending(session, message.getRequestId());
        if (pending == null) {
            return;
        }
        fireCommandResult(session, message);
        if (pending.type == Command.Type.LOGIN || pending.initialSync) {
            terminateSession(session, false, null, null);
        }
    }

    private void handleTaskList(Session session, Message message) {
        PendingRequest pending = takePending(session, message.getRequestId());
        if (pending == null) {
            return;
        }
        requirePendingType(pending, Command.Type.GET_TASKS, message.getType());

        acceptTaskSnapshot(session, message.getTasks(), message.getRevision());
        fireCommandResult(session, message);

        if (pending.initialSync) {
            if (!message.getRequestId().equals(session.initialTasksRequestId)) {
                throw new IllegalArgumentException("初始 TASK_LIST 的 requestId 不一致");
            }
            if (transitionStateIfCurrent(
                    session,
                    ConnectionState.INITIAL_SYNC,
                    ConnectionState.CONNECTED)) {
                fireConnectionChanged(session, true);
            }
        }
    }

    private void handleTaskUpdated(Session session, Message message) {
        acceptTaskSnapshot(session, message.getTasks(), message.getRevision());
    }

    private void handleVersionConflict(Session session, Message message) {
        PendingRequest pending = takePending(session, message.getRequestId());
        if (pending == null) {
            return;
        }
        if (pending.type != Command.Type.UPDATE_TASK
                && pending.type != Command.Type.DELETE_TASK) {
            throw new IllegalArgumentException("VERSION_CONFLICT 對應到不合法的命令類型");
        }
        fireCommandResult(session, message);
    }

    private void acceptTaskSnapshot(Session session, List<Task> tasks, long revision) {
        List<Task> snapshot = Collections.unmodifiableList(new ArrayList<Task>(tasks));
        boolean accepted = false;
        synchronized (session.revisionLock) {
            if (revision > session.latestRevision) {
                session.latestRevision = revision;
                session.latestTasks = snapshot;
                accepted = true;
            }
        }
        if (accepted) {
            fireTasksUpdated(session, snapshot);
        }
    }

    private String submitConnectedCommand(Command command) {
        final Session session;
        synchronized (stateLock) {
            session = currentSession;
            if (state != ConnectionState.CONNECTED
                    || session == null
                    || session.closed.get()) {
                throw new IllegalStateException("尚未連線或尚未完成初始任務同步");
            }
            registerPending(session, command, false, REQUEST_TIMEOUT_MILLIS);
        }

        try {
            enqueueRegisteredCommand(session, command, true);
        } catch (RejectedExecutionException exception) {
            removePending(session, command.getRequestId());
            throw new IllegalStateException("目前連線已無法傳送命令", exception);
        }
        return command.getRequestId();
    }

    private void enqueueRegisteredCommand(
            final Session session,
            final Command command,
            boolean throwOnRejected) {
        try {
            session.sender.execute(new Runnable() {
                @Override
                public void run() {
                    if (!canSendCommand(session, command)) {
                        removePending(session, command.getRequestId());
                        return;
                    }
                    try {
                        writeCommand(session, command);
                    } catch (IOException exception) {
                        terminateSession(
                                session,
                                false,
                                "命令傳送失敗：" + safeMessage(exception),
                                exception);
                    }
                }
            });
        } catch (RejectedExecutionException exception) {
            removePending(session, command.getRequestId());
            if (throwOnRejected) {
                throw exception;
            }
            terminateSession(session, false, "無法提交命令傳送工作。", exception);
        }
    }

    private boolean canSendCommand(Session session, Command command) {
        if (!isCurrentSession(session)
                || session.closed.get()
                || session.intentionalClose.get()
                || !session.pending.containsKey(command.getRequestId())) {
            return false;
        }
        if (command.getType() == Command.Type.GET_TASKS
                && command.getRequestId().equals(session.initialTasksRequestId)) {
            return state == ConnectionState.INITIAL_SYNC;
        }
        return state == ConnectionState.CONNECTED;
    }

    private void writeCommand(Session session, Command command) throws IOException {
        ObjectOutputStream output = session.output;
        if (output == null) {
            throw new SocketException("物件輸出串流尚未建立");
        }
        output.reset();
        output.writeObject(command);
        output.flush();
    }

    private void registerPending(
            final Session session,
            Command command,
            boolean initialSync,
            int timeoutMillis) {
        final PendingRequest pending = new PendingRequest(
                command.getRequestId(),
                command.getType(),
                session.generation,
                initialSync,
                System.nanoTime());
        PendingRequest previous = session.pending.putIfAbsent(command.getRequestId(), pending);
        if (previous != null) {
            throw new IllegalStateException("requestId 重複：" + command.getRequestId());
        }
        pending.timeoutFuture = TIMEOUT_EXECUTOR.schedule(new Runnable() {
            @Override
            public void run() {
                handleRequestTimeout(session, pending);
            }
        }, timeoutMillis, TimeUnit.MILLISECONDS);
    }

    private void handleRequestTimeout(Session session, PendingRequest pending) {
        if (!session.pending.remove(pending.requestId, pending)) {
            return;
        }
        rememberExpiredRequest(session, pending.requestId);

        if (pending.type == Command.Type.LOGIN) {
            terminateSession(session, false, "登入等待 Server 回應逾時。", null);
        } else if (pending.initialSync) {
            terminateSession(session, false, "初始任務清單同步逾時。", null);
        } else {
            String requestLabel = " [requestId=" + pending.requestId + "]";
            String detail = isMutation(pending.type)
                    ? "請求逾時" + requestLabel
                            + "，Server 是否已完成異動目前無法確認；請重新取得任務清單。"
                    : "查詢請求等待 Server 回應逾時" + requestLabel + "。";
            fireError(session, detail);
        }
    }

    private PendingRequest takePending(Session session, String requestId) {
        PendingRequest pending = session.pending.remove(requestId);
        if (pending != null) {
            cancelTimeout(pending);
            return pending;
        }
        if (session.expiredRequestIds.remove(requestId) != null) {
            return null;
        }
        cleanupExpiredRequests(session);
        fireError(session, "已忽略無法對應或過晚的 Server 回應 [requestId="
                + requestId + "]。請重新整理任務清單確認狀態。");
        return null;
    }

    private void removePending(Session session, String requestId) {
        PendingRequest pending = session.pending.remove(requestId);
        cancelTimeout(pending);
    }

    private static void cancelTimeout(PendingRequest pending) {
        if (pending != null && pending.timeoutFuture != null) {
            pending.timeoutFuture.cancel(false);
        }
    }

    private static void requirePendingType(
            PendingRequest pending,
            Command.Type expected,
            Message.Type actualMessage) {
        if (pending.type != expected) {
            throw new IllegalArgumentException(
                    actualMessage + " 不可對應到 " + pending.type);
        }
    }

    private void terminateSession(
            Session session,
            boolean intentional,
            String errorMessage,
            Throwable cause) {
        if (!session.closed.compareAndSet(false, true)) {
            return;
        }
        if (intentional) {
            session.intentionalClose.set(true);
        }

        boolean hasUncertainMutation = false;
        for (PendingRequest pending : session.pending.values()) {
            cancelTimeout(pending);
            if (isMutation(pending.type)) {
                hasUncertainMutation = true;
            }
        }
        session.pending.clear();
        session.expiredRequestIds.clear();

        closeQuietly(session.socket);
        closeQuietly(session.input);
        closeQuietly(session.output);
        session.sender.shutdownNow();

        synchronized (stateLock) {
            if (currentSession == session) {
                currentSession = null;
                state = ConnectionState.DISCONNECTED;
            }
        }

        fireConnectionChanged(session, false);
        if (!intentional && errorMessage != null) {
            String detail = errorMessage;
            if (hasUncertainMutation) {
                detail += " 尚未收到確認的任務異動結果可能不明，請重新連線後同步資料。";
            }
            fireError(session, detail);
        }

        if (cause != null && Boolean.getBoolean("taskmanager.client.debug")) {
            cause.printStackTrace(System.err);
        }
    }

    private boolean transitionStateIfCurrent(
            Session session,
            ConnectionState expectedState,
            ConnectionState newState) {
        synchronized (stateLock) {
            if (currentSession != session
                    || session.closed.get()
                    || session.intentionalClose.get()
                    || state != expectedState) {
                return false;
            }
            state = newState;
            return true;
        }
    }

    private boolean isCurrentSession(Session session) {
        return currentSession == session
                && generationCounter.get() == session.generation;
    }

    private boolean isLatestGeneration(Session session) {
        return generationCounter.get() == session.generation;
    }

    private void fireTasksUpdated(final Session session, final List<Task> tasks) {
        dispatchOnEdt(session, new ListenerAction() {
            @Override
            public void invoke(TaskEventListener listener) {
                listener.onTasksUpdated(tasks);
            }
        });
    }

    private void fireConnectionChanged(final Session session, final boolean connected) {
        if (connected) {
            if (!session.connectedEventSent.compareAndSet(false, true)) {
                return;
            }
        } else if (!session.disconnectedEventSent.compareAndSet(false, true)) {
            return;
        }
        dispatchOnEdt(session, new ListenerAction() {
            @Override
            public void invoke(TaskEventListener listener) {
                listener.onConnectionChanged(connected);
            }
        });
    }

    private void fireCommandResult(final Session session, final Message message) {
        dispatchOnEdt(session, new ListenerAction() {
            @Override
            public void invoke(TaskEventListener listener) {
                listener.onCommandResult(message);
            }
        });
    }

    private void fireError(final Session session, final String message) {
        dispatchOnEdt(session, new ListenerAction() {
            @Override
            public void invoke(TaskEventListener listener) {
                listener.onError(message);
            }
        });
    }

    private void dispatchOnEdt(final Session session, final ListenerAction action) {
        // 【設計模式二：Observer Pattern】【Notify】回呼統一安排到 Swing EDT。
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                if (!isLatestGeneration(session)) {
                    return;
                }
                for (TaskEventListener listener : listeners) {
                    try {
                        action.invoke(listener);
                    } catch (RuntimeException exception) {
                        if (Boolean.getBoolean("taskmanager.client.debug")) {
                            exception.printStackTrace(System.err);
                        }
                    }
                }
            }
        });
    }

    private static void validateMessage(Message message) {
        if (message.getType() == null) {
            throw new IllegalArgumentException("Message.type 不可為 null");
        }
        if (isBlank(message.getMessage())) {
            throw new IllegalArgumentException("Message.message 不可為空白");
        }

        List<Task> tasks = message.getTasks();
        if (tasks == null) {
            throw new IllegalArgumentException("Message.tasks 不可為 null");
        }
        if (tasks.size() > MAX_TASKS_PER_SNAPSHOT) {
            throw new IllegalArgumentException("任務清單超過允許的數量");
        }
        for (Task task : tasks) {
            validateTask(task);
        }

        switch (message.getType()) {
            case TASK_UPDATED:
                if (message.getRequestId() != null
                        || message.getTask() != null
                        || message.getRevision() < 0L) {
                    throw new IllegalArgumentException("TASK_UPDATED 欄位不符合協定");
                }
                break;
            case TASK_LIST:
                if (isBlank(message.getRequestId())
                        || message.getTask() != null
                        || message.getRevision() < 0L) {
                    throw new IllegalArgumentException("TASK_LIST 欄位不符合協定");
                }
                break;
            case VERSION_CONFLICT:
                if (isBlank(message.getRequestId())
                        || !tasks.isEmpty()
                        || message.getRevision() != -1L) {
                    throw new IllegalArgumentException("VERSION_CONFLICT 欄位不符合協定");
                }
                if (message.getTask() != null) {
                    validateTask(message.getTask());
                }
                break;
            case LOGIN_SUCCESS:
            case SUCCESS:
            case ERROR:
                if (isBlank(message.getRequestId())
                        || !tasks.isEmpty()
                        || message.getTask() != null
                        || message.getRevision() != -1L) {
                    throw new IllegalArgumentException(message.getType() + " 欄位不符合協定");
                }
                break;
            default:
                throw new IllegalArgumentException("未知 Message Type");
        }
    }

    private static void validateTask(Task task) {
        if (task == null || task.getVersion() < 1) {
            throw new IllegalArgumentException("Server 清單只能包含 version >= 1 的正式任務");
        }
        new Task(
                task.getId(),
                task.getTitle(),
                task.getDescription(),
                task.getAssignee(),
                task.getDueDate(),
                task.getStatus(),
                task.getVersion(),
                task.getCreatedBy(),
                task.getCreatedAt(),
                task.getUpdatedBy(),
                task.getUpdatedAt());
    }

    private static ObjectInputFilter.Status filterIncomingObject(ObjectInputFilter.FilterInfo info) {
        if (info.depth() > MAX_FILTER_DEPTH
                || (info.arrayLength() >= 0L && info.arrayLength() > MAX_FILTER_ARRAY_LENGTH)) {
            return ObjectInputFilter.Status.REJECTED;
        }

        Class<?> serialClass = info.serialClass();
        if (serialClass == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        if (serialClass.isArray()) {
            Class<?> component = serialClass;
            while (component.isArray()) {
                component = component.getComponentType();
            }
            if (component.isPrimitive()
                    || component == Object.class
                    || component == String.class
                    || component.getName().startsWith("shared.")) {
                return ObjectInputFilter.Status.ALLOWED;
            }
            return ObjectInputFilter.Status.REJECTED;
        }

        String name = serialClass.getName();
        if (name.startsWith("shared.")
                || name.equals("java.lang.String")
                || name.equals("java.lang.Enum")
                || name.equals("java.lang.Object")
                || name.equals("java.util.ArrayList")
                || name.equals("java.time.Ser")
                || name.equals("java.time.LocalDate")
                || name.equals("java.time.LocalDateTime")
                || name.equals("java.time.LocalTime")) {
            return ObjectInputFilter.Status.ALLOWED;
        }
        return ObjectInputFilter.Status.REJECTED;
    }

    private static void rememberExpiredRequest(Session session, String requestId) {
        long now = System.nanoTime();
        session.expiredRequestIds.put(requestId, Long.valueOf(now));
        cleanupExpiredRequests(session);
        while (session.expiredRequestIds.size() > MAX_EXPIRED_REQUEST_IDS) {
            String oldestId = null;
            long oldestTime = Long.MAX_VALUE;
            for (Map.Entry<String, Long> entry : session.expiredRequestIds.entrySet()) {
                long time = entry.getValue().longValue();
                if (time < oldestTime) {
                    oldestTime = time;
                    oldestId = entry.getKey();
                }
            }
            if (oldestId == null) {
                break;
            }
            session.expiredRequestIds.remove(oldestId);
        }
    }

    private static void cleanupExpiredRequests(Session session) {
        long cutoff = System.nanoTime() - EXPIRED_REQUEST_TTL_NANOS;
        for (Map.Entry<String, Long> entry : session.expiredRequestIds.entrySet()) {
            if (entry.getValue().longValue() < cutoff) {
                session.expiredRequestIds.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private static boolean isMutation(Command.Type type) {
        return type == Command.Type.ADD_TASK
                || type == Command.Type.UPDATE_TASK
                || type == Command.Type.DELETE_TASK;
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(fieldName + " 不可為 null 或空白");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return isBlank(message) ? throwable.getClass().getSimpleName() : message;
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // 關閉期間不覆蓋原本錯誤。
            }
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 關閉期間不覆蓋原本錯誤。
            }
        }
    }

    private static int timeoutProperty(String name, int defaultValue) {
        int value = Integer.getInteger(name, defaultValue).intValue();
        return Math.max(100, value);
    }

    private static ScheduledExecutorService createTimeoutExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
                2,
                daemonThreadFactory("NetworkClient-timeout-"));
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private static ThreadFactory daemonThreadFactory(final String prefix) {
        final AtomicInteger sequence = new AtomicInteger(0);
        return new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, prefix + sequence.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };
    }

    private enum ConnectionState {
        DISCONNECTED,
        CONNECTING,
        AUTHENTICATING,
        INITIAL_SYNC,
        CONNECTED,
        DISCONNECTING
    }

    private interface ListenerAction {
        void invoke(TaskEventListener listener);
    }

    private static final class PendingRequest {
        private final String requestId;
        private final Command.Type type;
        private final long generation;
        private final boolean initialSync;
        private final long submittedAtNanos;
        private volatile ScheduledFuture<?> timeoutFuture;

        private PendingRequest(
                String requestId,
                Command.Type type,
                long generation,
                boolean initialSync,
                long submittedAtNanos) {
            this.requestId = requestId;
            this.type = type;
            this.generation = generation;
            this.initialSync = initialSync;
            this.submittedAtNanos = submittedAtNanos;
        }
    }

    private static final class Session {
        private final long generation;
        private final String host;
        private final int port;
        private final String username;
        private final ExecutorService sender;
        private final ConcurrentMap<String, PendingRequest> pending =
                new ConcurrentHashMap<String, PendingRequest>();
        private final ConcurrentMap<String, Long> expiredRequestIds =
                new ConcurrentHashMap<String, Long>();
        private final AtomicBoolean intentionalClose = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean connectedEventSent = new AtomicBoolean(false);
        private final AtomicBoolean disconnectedEventSent = new AtomicBoolean(false);
        private final Object revisionLock = new Object();

        private volatile Socket socket;
        private volatile ObjectOutputStream output;
        private volatile ObjectInputStream input;
        private volatile Thread receiverThread;
        private volatile String initialTasksRequestId;
        private volatile long latestRevision = -1L;
        private volatile List<Task> latestTasks = Collections.emptyList();

        private Session(long generation, String host, int port, String username) {
            this.generation = generation;
            this.host = host;
            this.port = port;
            this.username = username;
            this.sender = Executors.newSingleThreadExecutor(
                    daemonThreadFactory("NetworkClient-sender-" + generation + "-"));
        }
    }
}
