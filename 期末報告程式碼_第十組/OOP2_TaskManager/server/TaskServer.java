package server;

import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import shared.Command;
import shared.Message;
import shared.Task;

/**
 * 多人協作待辦事項管理系統正式 Server。
 *
 * <p>負責 TCP 連線、動態登入身分、Command Pattern 分派、資源清理及多人廣播。</p>
 */
public final class TaskServer {
    public static final int DEFAULT_PORT = 5000;
    public static final String DEFAULT_DATA_FILE = "data/tasks.dat";

    private static final int MAX_ARRAY_LENGTH = 10_000;

    private final int configuredPort;
    private final TaskService taskService;
    private final CommandDispatcher commandDispatcher;
    private final ConcurrentHashMap<String, ClientHandler> onlineClients =
            new ConcurrentHashMap<String, ClientHandler>();
    private final Set<ClientHandler> allConnections = ConcurrentHashMap.newKeySet();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private final ExecutorService broadcastPool = Executors.newCachedThreadPool();
    private final AtomicBoolean shutdownStarted = new AtomicBoolean(false);

    private volatile boolean running;
    private volatile ServerSocket serverSocket;

    public TaskServer(int port, TaskService taskService) {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("port 必須介於 0 與 65535 之間");
        }
        if (taskService == null) {
            throw new IllegalArgumentException("taskService 不可為 null");
        }
        this.configuredPort = port;
        this.taskService = taskService;
        this.commandDispatcher = new CommandDispatcher(taskService);
    }

    /** 在目前執行緒啟動阻塞式 accept 迴圈。 */
    public void start() {
        if (running || shutdownStarted.get()) {
            throw new IllegalStateException("Server 已啟動或已關閉");
        }
        running = true;
        try {
            ServerSocket listener = new ServerSocket(configuredPort);
            serverSocket = listener;
            log("伺服器已啟動，監聽 Port: " + listener.getLocalPort());
            while (running) {
                try {
                    Socket socket = listener.accept();
                    socket.setTcpNoDelay(true);
                    ClientHandler handler = new ClientHandler(socket);
                    allConnections.add(handler);
                    clientPool.execute(handler);
                } catch (SocketException exception) {
                    if (running) {
                        log("接受連線失敗: " + exception.getMessage());
                    }
                    break;
                } catch (RejectedExecutionException exception) {
                    log("Server 正在關閉，拒絕新連線。");
                    break;
                }
            }
        } catch (IOException exception) {
            if (running) {
                log("伺服器啟動或執行失敗: " + exception.getMessage());
            }
        } finally {
            shutdown();
        }
    }

    /** 關閉監聽 Socket、所有已登入與未登入連線，以及背景執行緒。 */
    public void shutdown() {
        if (!shutdownStarted.compareAndSet(false, true)) {
            return;
        }
        running = false;
        closeServerSocket();
        for (ClientHandler handler : allConnections) {
            handler.closeSilently();
        }
        onlineClients.clear();
        allConnections.clear();
        clientPool.shutdownNow();
        broadcastPool.shutdownNow();
        log("伺服器已停止。");
    }

    /** @return 已綁定的實際 Port；尚未啟動時回傳建構時的設定值 */
    public int getBoundPort() {
        ServerSocket listener = serverSocket;
        return listener == null ? configuredPort : listener.getLocalPort();
    }

    /** @return 目前動態登入人數，供狀態顯示與整合測試使用 */
    public int getOnlineUserCount() {
        return onlineClients.size();
    }

    private void broadcastTaskUpdated(TaskService.TaskSnapshot snapshot) {
        final Message update = Message.taskUpdated(
                snapshot.getTasks(),
                snapshot.getRevision());
        for (final ClientHandler client : onlineClients.values()) {
            try {
                broadcastPool.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (!client.sendMessage(update)) {
                            client.closeSilently();
                        }
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // Server 關閉期間不再提交廣播。
            }
        }
    }

    private void closeServerSocket() {
        ServerSocket listener = serverSocket;
        if (listener != null && !listener.isClosed()) {
            try {
                listener.close();
            } catch (IOException ignored) {
                // shutdown 保持冪等。
            }
        }
    }

    private void log(String message) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        System.out.println("[" + time + "] " + message);
    }

    /** 單一 Socket 的連線生命週期。 */
    private final class ClientHandler implements Runnable {
        private final Socket socket;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private volatile ObjectOutputStream output;
        private volatile ObjectInputStream input;
        private volatile String loggedInUser;
        private volatile String loginKey;

        private ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            String remoteAddress = String.valueOf(socket.getRemoteSocketAddress());
            try {
                output = new ObjectOutputStream(socket.getOutputStream());
                output.flush();
                input = new ObjectInputStream(socket.getInputStream());
                input.setObjectInputFilter(TaskServer::filterIncomingObject);

                while (running && !closed.get()) {
                    Object received = input.readObject();
                    if (!(received instanceof Command)) {
                        throw new IOException("收到非 Command 物件");
                    }
                    Command command = (Command) received;
                    if (!handleCommand(command)) {
                        break;
                    }
                }
            } catch (EOFException | SocketException ignored) {
                // 正常登出、Client 關閉或網路中斷。
            } catch (IOException | ClassNotFoundException | RuntimeException exception) {
                if (running && !closed.get()) {
                    log("連線處理異常 (" + remoteAddress + "): " + exception.getMessage());
                }
            } finally {
                cleanupConnection();
            }
        }

        /**
         * 登入、登出屬於連線生命週期；任務查詢與 CRUD 則交給 CommandDispatcher。
         *
         * @return 是否繼續讀取此連線
         */
        private boolean handleCommand(Command command) {
            String requestId = command == null ? null : command.getRequestId();
            if (requestId == null || requestId.trim().isEmpty() || command.getType() == null) {
                return false;
            }
            requestId = requestId.trim();

            String validationError = validateCommand(command);
            if (validationError != null) {
                sendMessage(Message.error(requestId, validationError));
                return true;
            }

            if (command.getType() == Command.Type.LOGIN) {
                handleLogin(requestId, command.getUsername());
                return true;
            }
            if (command.getType() == Command.Type.LOGOUT) {
                sendMessage(Message.success(requestId, "已成功登出。"));
                return false;
            }
            if (!ensureAuthenticated(requestId)) {
                return true;
            }

            CommandExecutionResult result;
            try {
                // 【Invoker】正式系統實際透過 CommandDispatcher 執行命令。
                result = commandDispatcher.dispatch(command, loggedInUser);
            } catch (IllegalArgumentException exception) {
                sendMessage(Message.error(requestId, exception.getMessage()));
                return true;
            }

            sendMessage(result.getResponse());
            if (result.shouldBroadcast()) {
                broadcastTaskUpdated(result.getBroadcastSnapshot());
            }
            return true;
        }

        private void handleLogin(String requestId, String rawUsername) {
            if (loggedInUser != null) {
                sendMessage(Message.error(requestId, "此連線已完成登入，不能重複登入。"));
                return;
            }
            String displayName = rawUsername == null ? "" : rawUsername.trim();
            if (displayName.isEmpty()) {
                sendMessage(Message.error(requestId, "使用者名稱不可為空白。"));
                return;
            }

            String identityKey = displayName.toLowerCase(Locale.ROOT);
            ClientHandler existing = onlineClients.putIfAbsent(identityKey, this);
            if (existing != null) {
                sendMessage(Message.error(
                        requestId,
                        "使用者名稱「" + displayName + "」目前已登入。英文大小寫視為相同名稱。"));
                return;
            }

            loggedInUser = displayName;
            loginKey = identityKey;
            log("使用者「" + displayName + "」已登入，目前在線: " + onlineClients.size());
            sendMessage(Message.loginSuccess(requestId, "歡迎，" + displayName + "！"));
        }

        private boolean ensureAuthenticated(String requestId) {
            if (loggedInUser == null) {
                sendMessage(Message.error(requestId, "尚未登入，無法執行此操作。"));
                return false;
            }
            return true;
        }

        /** 每個 Client 輸出串流以 synchronized 保證物件不交錯。 */
        private synchronized boolean sendMessage(Message message) {
            if (message == null || output == null || socket.isClosed() || closed.get()) {
                return false;
            }
            try {
                output.reset();
                output.writeObject(message);
                output.flush();
                return true;
            } catch (IOException exception) {
                return false;
            }
        }

        private void cleanupConnection() {
            if (loginKey != null) {
                boolean removed = onlineClients.remove(loginKey, this);
                if (removed) {
                    log("使用者「" + loggedInUser + "」已離線並釋放名稱，目前在線: "
                            + onlineClients.size());
                }
            }
            loginKey = null;
            loggedInUser = null;
            allConnections.remove(this);
            closeSilently();
        }

        private void closeSilently() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                socket.close();
            } catch (IOException ignored) {
                // 清理不覆蓋原錯誤。
            }
        }
    }

    private static String validateCommand(Command command) {
        switch (command.getType()) {
            case LOGIN:
                return command.getUsername() == null || command.getUsername().trim().isEmpty()
                        ? "LOGIN 缺少有效使用者名稱。"
                        : null;
            case LOGOUT:
            case GET_TASKS:
                return command.getTask() != null
                                || command.getTaskId() != null
                                || command.getExpectedVersion() != 0
                        ? command.getType() + " 欄位不符合協定。"
                        : null;
            case ADD_TASK:
                if (command.getTask() == null || command.getTask().getVersion() != 0) {
                    return "ADD_TASK 必須提供 version 0 的草稿。";
                }
                return validateDraft(command.getTask());
            case UPDATE_TASK:
                if (command.getTask() == null
                        || command.getExpectedVersion() < 1
                        || command.getTask().getVersion() != command.getExpectedVersion()) {
                    return "UPDATE_TASK 缺少有效正式任務或版本。";
                }
                return validateFormalTask(command.getTask());
            case DELETE_TASK:
                return command.getTaskId() == null
                                || command.getTaskId().trim().isEmpty()
                                || command.getExpectedVersion() < 1
                        ? "DELETE_TASK 缺少有效 ID 或版本。"
                        : null;
            default:
                return "不支援的命令類型。";
        }
    }

    private static String validateDraft(Task task) {
        try {
            Task.newDraft(
                    task.getTitle(),
                    task.getDescription(),
                    task.getAssignee(),
                    task.getDueDate());
            return null;
        } catch (IllegalArgumentException exception) {
            return "任務草稿不合法：" + exception.getMessage();
        }
    }

    private static String validateFormalTask(Task task) {
        if (task.getVersion() < 1) {
            return "正式任務 version 必須大於等於 1。";
        }
        try {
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
            return null;
        } catch (IllegalArgumentException exception) {
            return "正式任務不合法：" + exception.getMessage();
        }
    }

    private static ObjectInputFilter.Status filterIncomingObject(
            ObjectInputFilter.FilterInfo info) {
        if (info.depth() > 24L
                || (info.arrayLength() >= 0L && info.arrayLength() > MAX_ARRAY_LENGTH)) {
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
            return component.isPrimitive()
                    || component == Object.class
                    || component == String.class
                    || component.getName().startsWith("shared.")
                    ? ObjectInputFilter.Status.ALLOWED
                    : ObjectInputFilter.Status.REJECTED;
        }
        String name = serialClass.getName();
        if (name.startsWith("shared.")
                || name.equals("java.lang.String")
                || name.equals("java.lang.Enum")
                || name.equals("java.lang.Object")
                || name.equals("java.time.Ser")
                || name.equals("java.time.LocalDate")
                || name.equals("java.time.LocalDateTime")
                || name.equals("java.time.LocalTime")) {
            return ObjectInputFilter.Status.ALLOWED;
        }
        return ObjectInputFilter.Status.REJECTED;
    }

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
                if (port < 1 || port > 65_535) {
                    throw new NumberFormatException("out of range");
                }
            } catch (NumberFormatException exception) {
                System.err.println("Port 必須介於 1～65535，改用預設值 " + DEFAULT_PORT + "。");
                port = DEFAULT_PORT;
            }
        }

        try {
            TaskStorage storage = new TaskStorage(DEFAULT_DATA_FILE);
            TaskService service = new TaskService(storage);
            final TaskServer server = new TaskServer(port, service);
            Runtime.getRuntime().addShutdownHook(new Thread(server::shutdown, "TaskServer-shutdown"));
            server.start();
        } catch (IOException | ClassNotFoundException exception) {
            System.err.println("伺服器初始化失敗，既有資料未被覆寫：" + exception.getMessage());
            exception.printStackTrace(System.err);
        }
    }
}
