package tests;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import shared.Command;
import shared.Message;
import shared.Task;

/**
 * NetworkClient 整合測試專用的 TCP 模擬 Server。
 *
 * <p>本類別只存在 tests 套件，不讀寫正式資料檔案。它使用真實 Socket 與 Java
 * 物件串流，實作足以驗證 Client 的登入、命令、廣播、衝突及斷線行為。</p>
 */
public final class MockTaskServer implements AutoCloseable {
    /** 測試特定連線失敗階段的 Server 行為。 */
    public enum Mode {
        NORMAL,
        REJECT_LOGIN,
        SILENT_LOGIN,
        SILENT_INITIAL_SYNC,
        STALL_STREAM_HEADER
    }

    private final Mode mode;
    private final ServerSocket serverSocket;
    private final ExecutorService workers;
    private final Thread acceptThread;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final CopyOnWriteArrayList<ClientHandler> clients =
            new CopyOnWriteArrayList<ClientHandler>();
    private final CopyOnWriteArrayList<Command> receivedCommands =
            new CopyOnWriteArrayList<Command>();
    private final Set<String> loggedInUsers = ConcurrentHashMap.newKeySet();
    private final Object taskLock = new Object();
    private final ArrayList<Task> tasks = new ArrayList<Task>();
    private final AtomicBoolean closeOnNextMutation = new AtomicBoolean(false);
    private final AtomicBoolean ignoreNextGetTasks = new AtomicBoolean(false);
    private final AtomicInteger capturedTaskListCount = new AtomicInteger(0);

    private volatile long revision;
    private volatile long taskListDelayMillis;

    /** 建立使用作業系統分配 Port 的一般模式模擬 Server。 */
    public MockTaskServer() throws IOException {
        this(Mode.NORMAL);
    }

    /**
     * 建立指定測試模式的模擬 Server。
     *
     * @param mode 連線及登入測試模式
     */
    public MockTaskServer(Mode mode) throws IOException {
        this.mode = mode;
        this.serverSocket = new ServerSocket(0);
        this.serverSocket.setSoTimeout(200);
        this.workers = Executors.newCachedThreadPool(daemonFactory("MockTaskServer-worker-"));
        this.acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "MockTaskServer-accept-" + getPort());
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    /** @return 模擬 Server 實際監聽的 Port */
    public int getPort() {
        return serverSocket.getLocalPort();
    }

    /** 設定 GET_TASKS 捕捉快照後延遲回覆的毫秒數。 */
    public void setTaskListDelayMillis(long delayMillis) {
        this.taskListDelayMillis = Math.max(0L, delayMillis);
    }

    /** 讓下一筆 ADD、UPDATE 或 DELETE 在收到後立刻斷線，不傳送結果。 */
    public void closeOnNextMutation() {
        closeOnNextMutation.set(true);
    }

    /** 讓下一筆 GET_TASKS 保持無回應，用於一般查詢逾時測試。 */
    public void ignoreNextGetTasks() {
        ignoreNextGetTasks.set(true);
    }

    /** @return 已完成清單快照捕捉的 GET_TASKS 數量 */
    public int getCapturedTaskListCount() {
        return capturedTaskListCount.get();
    }

    /** @return 目前已登入的連線數 */
    public int getLoggedInCount() {
        return loggedInUsers.size();
    }

    /** @return 已收到命令的安全快照 */
    public List<Command> getReceivedCommands() {
        return Collections.unmodifiableList(new ArrayList<Command>(receivedCommands));
    }

    /** 計算指定 Type 的已接收命令數量。 */
    public int countCommands(Command.Type type) {
        int count = 0;
        for (Command command : receivedCommands) {
            if (command.getType() == type) {
                count++;
            }
        }
        return count;
    }

    /** @return Server 目前正式任務清單的安全快照 */
    public List<Task> getTasks() {
        synchronized (taskLock) {
            return Collections.unmodifiableList(new ArrayList<Task>(tasks));
        }
    }

    /** @return Server 目前 revision */
    public long getRevision() {
        synchronized (taskLock) {
            return revision;
        }
    }

    /**
     * 以指定完整清單與 revision 取代模擬狀態，並選擇是否廣播。
     */
    public void replaceState(List<Task> newTasks, long newRevision, boolean broadcast)
            throws IOException {
        List<Task> snapshot;
        synchronized (taskLock) {
            tasks.clear();
            tasks.addAll(newTasks);
            revision = newRevision;
            snapshot = new ArrayList<Task>(tasks);
        }
        if (broadcast) {
            broadcast(Message.taskUpdated(snapshot, newRevision));
        }
    }

    /** 傳送指定 revision 的完整清單廣播，但不改變 Server 內部狀態。 */
    public void broadcastSnapshot(List<Task> snapshot, long snapshotRevision) throws IOException {
        broadcast(Message.taskUpdated(snapshot, snapshotRevision));
    }

    /** 向所有已登入 Client 傳送任意物件，用於反序列化安全測試。 */
    public void sendRawObject(Object object) throws IOException {
        IOException failure = null;
        for (ClientHandler client : clients) {
            if (client.username != null) {
                try {
                    client.sendRaw(object);
                } catch (IOException exception) {
                    failure = exception;
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** 強制關閉所有現有 Client 連線。 */
    public void closeAllClientConnections() {
        for (ClientHandler client : clients) {
            client.close();
        }
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        closeQuietly(serverSocket);
        closeAllClientConnections();
        workers.shutdownNow();
        try {
            acceptThread.join(1_000L);
            workers.awaitTermination(1L, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                final Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                workers.execute(new Runnable() {
                    @Override
                    public void run() {
                        handleAcceptedSocket(socket);
                    }
                });
            } catch (SocketTimeoutException ignored) {
                // 定期檢查 running。
            } catch (SocketException exception) {
                if (running.get()) {
                    exception.printStackTrace(System.err);
                }
            } catch (IOException exception) {
                if (running.get()) {
                    exception.printStackTrace(System.err);
                }
            }
        }
    }

    private void handleAcceptedSocket(Socket socket) {
        if (mode == Mode.STALL_STREAM_HEADER) {
            while (running.get() && !socket.isClosed()) {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            closeQuietly(socket);
            return;
        }

        ClientHandler handler = null;
        try {
            ObjectOutputStream output = new ObjectOutputStream(socket.getOutputStream());
            output.flush();
            ObjectInputStream input = new ObjectInputStream(socket.getInputStream());
            handler = new ClientHandler(socket, input, output);
            clients.add(handler);
            handler.run();
        } catch (EOFException ignored) {
            // Client 正常關閉。
        } catch (SocketException ignored) {
            // 測試中主動關閉連線。
        } catch (IOException exception) {
            if (running.get()) {
                exception.printStackTrace(System.err);
            }
        } catch (ClassNotFoundException exception) {
            if (running.get()) {
                exception.printStackTrace(System.err);
            }
        } finally {
            if (handler != null) {
                handler.close();
            } else {
                closeQuietly(socket);
            }
        }
    }

    private void processCommand(ClientHandler client, Command command) throws IOException {
        receivedCommands.add(command);
        switch (command.getType()) {
            case LOGIN:
                processLogin(client, command);
                break;
            case LOGOUT:
                client.send(Message.success(command.getRequestId(), "登出成功。"));
                client.keepRunning = false;
                break;
            case GET_TASKS:
                requireLogin(client, command);
                processGetTasks(client, command);
                break;
            case ADD_TASK:
                requireLogin(client, command);
                if (closeForUnconfirmedMutation(client)) {
                    return;
                }
                processAdd(client, command);
                break;
            case UPDATE_TASK:
                requireLogin(client, command);
                if (closeForUnconfirmedMutation(client)) {
                    return;
                }
                processUpdate(client, command);
                break;
            case DELETE_TASK:
                requireLogin(client, command);
                if (closeForUnconfirmedMutation(client)) {
                    return;
                }
                processDelete(client, command);
                break;
            default:
                client.send(Message.error(command.getRequestId(), "不支援的命令。"));
                break;
        }
    }

    private void processLogin(ClientHandler client, Command command) throws IOException {
        if (mode == Mode.SILENT_LOGIN) {
            return;
        }
        if (mode == Mode.REJECT_LOGIN) {
            client.send(Message.error(command.getRequestId(), "登入被測試 Server 拒絕。"));
            return;
        }

        String username = command.getUsername() == null ? "" : command.getUsername().trim();
        if (username.isEmpty()) {
            client.send(Message.error(command.getRequestId(), "姓名不可空白。"));
            return;
        }
        if (!loggedInUsers.add(username)) {
            client.send(Message.error(command.getRequestId(), "相同名稱已登入。"));
            return;
        }
        client.username = username;
        client.send(Message.loginSuccess(command.getRequestId(), "登入成功。"));
    }

    private void processGetTasks(ClientHandler client, Command command) throws IOException {
        final List<Task> snapshot;
        final long snapshotRevision;
        synchronized (taskLock) {
            snapshot = new ArrayList<Task>(tasks);
            snapshotRevision = revision;
        }
        capturedTaskListCount.incrementAndGet();
        if (mode == Mode.SILENT_INITIAL_SYNC) {
            return;
        }
        if (ignoreNextGetTasks.compareAndSet(true, false)) {
            return;
        }
        sleep(taskListDelayMillis);
        if (client.keepRunning) {
            client.send(Message.taskList(command.getRequestId(), snapshot, snapshotRevision));
        }
    }

    private void processAdd(ClientHandler client, Command command) throws IOException {
        Task draft = command.getTask();
        if (draft == null || draft.getVersion() != 0) {
            client.send(Message.error(command.getRequestId(), "新增草稿不合法。"));
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        Task official = new Task(
                UUID.randomUUID().toString(),
                draft.getTitle(),
                draft.getDescription(),
                draft.getAssignee(),
                draft.getDueDate(),
                draft.getStatus(),
                1,
                client.username,
                now,
                client.username,
                now);
        synchronized (taskLock) {
            tasks.add(official);
            revision++;
        }
        client.send(Message.success(command.getRequestId(), "新增成功。"));
        broadcastCurrentState();
    }

    private void processUpdate(ClientHandler client, Command command) throws IOException {
        Task requested = command.getTask();
        Task current;
        int index;
        synchronized (taskLock) {
            index = findTaskIndex(requested == null ? null : requested.getId());
            current = index < 0 ? null : tasks.get(index);
            if (current == null || requested.getVersion() != current.getVersion()) {
                client.send(Message.versionConflict(
                        command.getRequestId(), "任務版本衝突。", current));
                return;
            }
            Task updated = new Task(
                    current.getId(),
                    requested.getTitle(),
                    requested.getDescription(),
                    requested.getAssignee(),
                    requested.getDueDate(),
                    requested.getStatus(),
                    current.getVersion() + 1,
                    current.getCreatedBy(),
                    current.getCreatedAt(),
                    client.username,
                    LocalDateTime.now());
            tasks.set(index, updated);
            revision++;
        }
        client.send(Message.success(command.getRequestId(), "修改成功。"));
        broadcastCurrentState();
    }

    private void processDelete(ClientHandler client, Command command) throws IOException {
        Task current;
        int index;
        synchronized (taskLock) {
            index = findTaskIndex(command.getTaskId());
            current = index < 0 ? null : tasks.get(index);
            if (current == null || command.getExpectedVersion() != current.getVersion()) {
                client.send(Message.versionConflict(
                        command.getRequestId(), "刪除版本衝突。", current));
                return;
            }
            tasks.remove(index);
            revision++;
        }
        client.send(Message.success(command.getRequestId(), "刪除成功。"));
        broadcastCurrentState();
    }

    private boolean closeForUnconfirmedMutation(ClientHandler client) {
        if (closeOnNextMutation.compareAndSet(true, false)) {
            client.close();
            return true;
        }
        return false;
    }

    private void requireLogin(ClientHandler client, Command command) throws IOException {
        if (client.username == null) {
            client.send(Message.error(command.getRequestId(), "尚未登入。"));
            throw new IOException("Client 尚未登入");
        }
    }

    private int findTaskIndex(String taskId) {
        if (taskId == null) {
            return -1;
        }
        for (int index = 0; index < tasks.size(); index++) {
            if (taskId.equals(tasks.get(index).getId())) {
                return index;
            }
        }
        return -1;
    }

    private void broadcastCurrentState() throws IOException {
        List<Task> snapshot;
        long currentRevision;
        synchronized (taskLock) {
            snapshot = new ArrayList<Task>(tasks);
            currentRevision = revision;
        }
        broadcast(Message.taskUpdated(snapshot, currentRevision));
    }

    private void broadcast(Message message) throws IOException {
        IOException failure = null;
        for (ClientHandler client : clients) {
            if (client.username != null && client.keepRunning) {
                try {
                    client.send(message);
                } catch (IOException exception) {
                    failure = exception;
                    client.close();
                }
            }
        }
        if (failure != null && clients.isEmpty()) {
            throw failure;
        }
    }

    private static void sleep(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static ThreadFactory daemonFactory(final String prefix) {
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

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // 測試清理不覆蓋原本結果。
            }
        }
    }

    private final class ClientHandler implements Closeable {
        private final Socket socket;
        private final ObjectInputStream input;
        private final ObjectOutputStream output;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private volatile boolean keepRunning = true;
        private volatile String username;

        private ClientHandler(
                Socket socket,
                ObjectInputStream input,
                ObjectOutputStream output) {
            this.socket = socket;
            this.input = input;
            this.output = output;
        }

        private void run() throws IOException, ClassNotFoundException {
            while (running.get() && keepRunning && !closed.get()) {
                Object object = input.readObject();
                if (!(object instanceof Command)) {
                    throw new IOException("Client 傳送的物件不是 Command");
                }
                processCommand(this, (Command) object);
            }
        }

        private synchronized void send(Message message) throws IOException {
            sendRaw(message);
        }

        private synchronized void sendRaw(Object object) throws IOException {
            output.reset();
            output.writeObject(object);
            output.flush();
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            keepRunning = false;
            if (username != null) {
                loggedInUsers.remove(username);
            }
            clients.remove(this);
            closeQuietly(socket);
            closeQuietly(input);
            closeQuietly(output);
        }
    }
}
