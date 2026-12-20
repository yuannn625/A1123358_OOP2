package server;

import shared.Command;
import shared.Message;

import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 多人協作待辦事項管理系統伺服器入口。
 * 負責 TCP 連線接收、動態使用者登入管理與即時清單廣播。
 */
public class TaskServer {
    public static final int DEFAULT_PORT = 8888;
    public static final String DEFAULT_DATA_FILE = "data/tasks.dat";

    private final int port;
    private final TaskService taskService;
    // 執行緒安全維護：正規化後的使用者名稱 -> 對應的連線處理器
    private final ConcurrentHashMap<String, ClientHandler> onlineClients = new ConcurrentHashMap<>();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private volatile boolean running = false;

    public TaskServer(int port, TaskService taskService) {
        this.port = port;
        this.taskService = taskService;
    }

    public void start() {
        running = true;
        log("伺服器啟動中，監聽 Port: " + port);
        try (ServerSocket serverSocket = new ServerSocket(port)) {
            log("伺服器已就緒，等待客戶端連線...");
            while (running) {
                Socket clientSocket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(clientSocket);
                clientPool.execute(handler);
            }
        } catch (IOException e) {
            if (running) {
                log("伺服器發生異常關閉: " + e.getMessage());
            }
        } finally {
            shutdown();
        }
    }

    public void shutdown() {
        running = false;
        for (ClientHandler handler : onlineClients.values()) {
            handler.closeSilently();
        }
        onlineClients.clear();
        clientPool.shutdownNow();
        log("伺服器已停止。");
    }

    /**
     * 觀察者模式廣播：將最新完整任務清單推送給所有已登入的 Client。
     */
    private void broadcastTaskUpdated() {
        Message updateMsg = Message.taskUpdated(
                taskService.getTaskSnapshot(),
                taskService.getRevision()
        );
        for (ClientHandler client : onlineClients.values()) {
            client.sendMessage(updateMsg);
        }
    }

    private void log(String msg) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        System.out.println("[" + time + "] " + msg);
    }

    /**
     * 處理單一 Client Socket 連線的執行緒工作單元。
     */
    private class ClientHandler implements Runnable {
        private final Socket socket;
        private ObjectOutputStream out;
        private ObjectInputStream in;
        private String loggedInUser = null;

        public ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            String remoteAddr = socket.getRemoteSocketAddress().toString();
            try {
                // 必須先建立 ObjectOutputStream 並 flush，避免與 Client 端發生握生死鎖
                out = new ObjectOutputStream(socket.getOutputStream());
                out.flush();
                in = new ObjectInputStream(socket.getInputStream());

                while (!socket.isClosed()) {
                    Object received = in.readObject();
                    if (!(received instanceof Command)) {
                        continue;
                    }
                    Command cmd = (Command) received;
                    boolean shouldDisconnect = handleCommand(cmd);
                    if (shouldDisconnect) {
                        break;
                    }
                }
            } catch (EOFException | SocketException e) {
                // Client 正常或異常中斷連線
            } catch (IOException | ClassNotFoundException e) {
                log("連線處理異常 (" + remoteAddr + "): " + e.getMessage());
            } finally {
                cleanupConnection(remoteAddr);
            }
        }

        /**
         * 分派並處理收到的 Command。
         *
         * @return true 代表處理完畢後應關閉此連線（如 LOGOUT）
         */
        private boolean handleCommand(Command cmd) {
            if (cmd.getType() == null || cmd.getRequestId() == null || cmd.getRequestId().trim().isEmpty()) {
                return false;
            }

            String requestId = cmd.getRequestId().trim();

            switch (cmd.getType()) {
                case LOGIN:
                    handleLogin(requestId, cmd.getUsername());
                    return false;

                case LOGOUT:
                    if (loggedInUser != null) {
                        log("使用者「" + loggedInUser + "」主動登出。");
                        sendMessage(Message.success(requestId, "已成功登出。"));
                    }
                    return true;

                case GET_TASKS:
                    if (!ensureAuthenticated(requestId)) {
                        return false;
                    }
                    sendMessage(taskService.getTasks(requestId));
                    return false;

                case ADD_TASK:
                    if (!ensureAuthenticated(requestId)) {
                        return false;
                    }
                    Message addResult = taskService.addTask(cmd, loggedInUser);
                    sendMessage(addResult);
                    if (addResult.getType() == Message.Type.SUCCESS) {
                        log("「" + loggedInUser + "」新增了一筆任務。");
                        broadcastTaskUpdated();
                    }
                    return false;

                case UPDATE_TASK:
                    if (!ensureAuthenticated(requestId)) {
                        return false;
                    }
                    Message updateResult = taskService.updateTask(cmd, loggedInUser);
                    sendMessage(updateResult);
                    if (updateResult.getType() == Message.Type.SUCCESS) {
                        log("「" + loggedInUser + "」更新了任務 " + cmd.getTask().getId() + "。");
                        broadcastTaskUpdated();
                    }
                    return false;

                case DELETE_TASK:
                    if (!ensureAuthenticated(requestId)) {
                        return false;
                    }
                    Message deleteResult = taskService.deleteTask(cmd, loggedInUser);
                    sendMessage(deleteResult);
                    if (deleteResult.getType() == Message.Type.SUCCESS) {
                        log("「" + loggedInUser + "」刪除了任務 " + cmd.getTaskId() + "。");
                        broadcastTaskUpdated();
                    }
                    return false;

                default:
                    sendMessage(Message.error(requestId, "不支援的命令類型。"));
                    return false;
            }
        }

        private void handleLogin(String requestId, String rawUsername) {
            if (loggedInUser != null) {
                sendMessage(Message.error(requestId, "此連線已登入為「" + loggedInUser + "」，請勿重複登入。"));
                return;
            }

            if (rawUsername == null || rawUsername.trim().isEmpty()) {
                sendMessage(Message.error(requestId, "使用者名稱不可為空白。"));
                return;
            }

            String normalizedName = rawUsername.trim();
            // 原子操作：若名稱未被占用才放入並綁定此 ClientHandler
            ClientHandler existing = onlineClients.putIfAbsent(normalizedName, this);
            if (existing != null) {
                sendMessage(Message.error(requestId, "使用者名稱「" + normalizedName + "」目前已有人登入，請更換名稱。"));
                return;
            }

            this.loggedInUser = normalizedName;
            log("使用者「" + normalizedName + "」已登入 (目前在線人數: " + onlineClients.size() + ")");
            sendMessage(Message.loginSuccess(requestId, "歡迎，" + normalizedName + "！"));
        }

        private boolean ensureAuthenticated(String requestId) {
            if (loggedInUser == null) {
                sendMessage(Message.error(requestId, "尚未登入，無法執行此操作。"));
                return false;
            }
            return true;
        }

        /**
         * 執行緒安全發送訊息給此 Client，並呼叫 reset() 避免物件序列化快取舊狀態。
         */
        public synchronized void sendMessage(Message msg) {
            if (out == null || socket.isClosed()) {
                return;
            }
            try {
                out.writeObject(msg);
                out.flush();
                out.reset();
            } catch (IOException e) {
                closeSilently();
            }
        }

        private void cleanupConnection(String remoteAddr) {
            if (loggedInUser != null) {
                // 僅移除確實綁定到當前 Handler 的名稱，避免誤刪新連線
                boolean removed = onlineClients.remove(loggedInUser, this);
                if (removed) {
                    log("使用者「" + loggedInUser + "」已離線並釋放名稱 (目前在線人數: " + onlineClients.size() + ")");
                }
                loggedInUser = null;
            }
            closeSilently();
        }

        public void closeSilently() {
            try {
                if (socket != null && !socket.isClosed()) {
                    socket.close();
                }
            } catch (IOException ignored) {
            }
        }
    }

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("無效的 Port 參數，改用預設值: " + DEFAULT_PORT);
            }
        }

        try {
            TaskStorage storage = new TaskStorage(DEFAULT_DATA_FILE);
            TaskService service = new TaskService(storage);
            TaskServer server = new TaskServer(port, service);
            server.start();
        } catch (Exception e) {
            System.err.println("伺服器初始化失敗: " + e.getMessage());
            e.printStackTrace();
        }
    }
}