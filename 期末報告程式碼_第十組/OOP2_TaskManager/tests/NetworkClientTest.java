package tests;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import client.NetworkClient;
import client.TaskEventListener;
import shared.Command;
import shared.Message;
import shared.Task;

/**
 * 不依賴正式 Server 或 GUI 的 NetworkClient TCP 整合測試。
 *
 * <p>執行前會縮短 Client 內部逾時，所有等待仍有明確上限。測試使用 main()
 * 與 AssertionError，不需要 JUnit 或其他外部套件。</p>
 */
public final class NetworkClientTest {
    private static final long WAIT_MILLIS = 5_000L;
    private static final Set<Integer> PASSED_REQUIREMENTS = new HashSet<Integer>();
    private static int assertions;

    private NetworkClientTest() {
    }

    public static void main(String[] args) throws Exception {
        configureTestTimeouts();
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                // 確保 EDT 已建立。
            }
        });

        testConnectionLoginAndReconnect();
        testConnectionFailuresAndTimeouts();
        testDuplicateLoginAndConnectionCancellation();
        testCommandsAndObservers();
        testThreeClientSynchronization();
        testInitialSynchronizationRace();
        testUnexpectedDisconnectAndNoRetry();
        testRevisionResetAndOldSessionIsolation();
        testDeserializationFilter();
        testThreadCleanup();

        for (int number = 1; number <= 44; number++) {
            check(PASSED_REQUIREMENTS.contains(Integer.valueOf(number)),
                    "驗收項目 " + number + " 尚未記錄通過");
        }

        flushEdt();
        System.out.println("RUNTIME_REQUIREMENTS_PASSED=44/44");
        System.out.println("TOTAL_ASSERTIONS=" + assertions);
    }

    private static void configureTestTimeouts() {
        System.setProperty("taskmanager.client.connectTimeoutMillis", "700");
        System.setProperty("taskmanager.client.handshakeTimeoutMillis", "700");
        System.setProperty("taskmanager.client.loginTimeoutMillis", "700");
        System.setProperty("taskmanager.client.initialSyncTimeoutMillis", "700");
        System.setProperty("taskmanager.client.requestTimeoutMillis", "900");
        System.setProperty("taskmanager.client.disconnectGraceMillis", "250");
    }

    private static void testConnectionLoginAndReconnect() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            server.setTaskListDelayMillis(150L);
            final NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.addListener(observer);

            final AtomicLong connectElapsed = new AtomicLong();
            SwingUtilities.invokeAndWait(new Runnable() {
                @Override
                public void run() {
                    long start = System.nanoTime();
                    client.connect(" 127.0.0.1 ", server.getPort(), "  中文 使用者  ");
                    connectElapsed.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            });
            boolean beforeInitialSync = !client.isConnected();
            await(client::isConnected, "中文使用者登入及初始同步");
            await(() -> observer.taskEventCount() >= 1, "空任務清單事件");

            pass(1, "正常建立 TCP 連線", client.isConnected());
            pass(2, "中文姓名正常登入", containsLoginUsername(server, "中文 使用者"));
            pass(4, "自動傳送初始 GET_TASKS", server.countCommands(Command.Type.GET_TASKS) >= 1);
            pass(5, "初始同步完成前 isConnected 為 false", beforeInitialSync);
            pass(6, "初始同步完成後 isConnected 為 true", client.isConnected());
            pass(7, "空任務清單正常同步", observer.latestTasks().isEmpty());
            pass(28, "相同 Observer 不重複註冊", observer.countConnectionValue(true) == 1);

            Thread.sleep(1_100L);
            check(client.isConnected(), "閒置連線不應因請求逾時設定而誤判斷線");

            final AtomicLong disconnectElapsed = new AtomicLong();
            int errorsBeforeDisconnect = observer.errorCount();
            SwingUtilities.invokeAndWait(new Runnable() {
                @Override
                public void run() {
                    long start = System.nanoTime();
                    client.disconnect();
                    disconnectElapsed.set(
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            });
            await(() -> observer.countConnectionValue(false) >= 1, "主動離線事件");
            await(() -> server.getLoggedInCount() == 0, "Server 釋放登入名稱");
            pass(37, "主動 disconnect 正常關閉", !client.isConnected());
            pass(38, "正常登出不產生錯誤通知",
                    observer.errorCount() == errorsBeforeDisconnect);

            connectEventually(client, "127.0.0.1", server.getPort(), "English User");
            await(client::isConnected, "英文姓名重新登入");
            pass(3, "英文姓名正常登入", containsLoginUsername(server, "English User"));
            pass(39, "可重新建立連線並登入", client.isConnected());

            final Task draft = Task.newDraft(
                    "EDT 非阻塞測試", "", "Any Assignee", LocalDate.now().plusDays(1L));
            final AtomicLong operationElapsed = new AtomicLong();
            SwingUtilities.invokeAndWait(new Runnable() {
                @Override
                public void run() {
                    long start = System.nanoTime();
                    client.addTask(draft);
                    operationElapsed.set(
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            });
            pass(51, "connect、disconnect 及任務操作不阻塞 EDT",
                    connectElapsed.get() < 200L
                            && disconnectElapsed.get() < 200L
                            && operationElapsed.get() < 200L);
            client.disconnect();
            await(() -> !client.isConnected(), "英文使用者離線");
        }
    }

    private static void testConnectionFailuresAndTimeouts() throws Exception {
        int unusedPort = findUnusedPort();
        NetworkClient refusedClient = new NetworkClient();
        TestObserver refusedObserver = new TestObserver();
        refusedClient.addListener(refusedObserver);
        refusedClient.connect("127.0.0.1", unusedPort, "Refused User");
        await(() -> refusedObserver.errorCount() >= 1, "連線拒絕錯誤");
        await(() -> refusedObserver.countConnectionValue(false) >= 1, "連線拒絕離線事件");
        pass(8, "連線拒絕能正確通知", !refusedClient.isConnected());
        pass(32, "網路錯誤事件正確", refusedObserver.errorCount() >= 1);

        try (MockTaskServer server = new MockTaskServer(MockTaskServer.Mode.REJECT_LOGIN)) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Rejected User");
            await(() -> observer.hasMessageType(Message.Type.ERROR), "登入失敗 ERROR");
            await(() -> observer.countConnectionValue(false) >= 1, "登入失敗離線事件");
            pass(9, "登入失敗能正確通知",
                    !client.isConnected() && observer.errorCount() == 0);
        }

        boolean streamTimeout = runTimeoutScenario(
                MockTaskServer.Mode.STALL_STREAM_HEADER, "物件串流建立逾時");
        boolean loginTimeout = runTimeoutScenario(
                MockTaskServer.Mode.SILENT_LOGIN, "登入等待 Server 回應逾時");
        boolean initialTimeout = runTimeoutScenario(
                MockTaskServer.Mode.SILENT_INITIAL_SYNC, "初始任務清單同步逾時");
        pass(10, "串流、登入及初始同步逾時均安全結束",
                streamTimeout && loginTimeout && initialTimeout);

        expectThrows(IllegalArgumentException.class,
                () -> new NetworkClient().connect(" ", 5000, "User"));
        expectThrows(IllegalArgumentException.class,
                () -> new NetworkClient().connect("localhost", 0, "User"));
        expectThrows(IllegalArgumentException.class,
                () -> new NetworkClient().connect("localhost", 5000, " "));
    }

    private static boolean runTimeoutScenario(MockTaskServer.Mode mode, String expected)
            throws Exception {
        try (MockTaskServer server = new MockTaskServer(mode)) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Timeout User " + mode);
            await(() -> observer.containsError(expected), "逾時通知：" + mode);
            await(() -> observer.countConnectionValue(false) >= 1, "逾時離線：" + mode);
            return !client.isConnected();
        }
    }

    private static void testDuplicateLoginAndConnectionCancellation() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient first = new NetworkClient();
            NetworkClient second = new NetworkClient();
            TestObserver firstObserver = new TestObserver();
            TestObserver secondObserver = new TestObserver();
            first.addListener(firstObserver);
            second.addListener(secondObserver);

            first.connect("127.0.0.1", server.getPort(), "Same Name");
            await(first::isConnected, "第一個同名使用者登入");
            second.connect("127.0.0.1", server.getPort(), " Same Name ");
            await(() -> secondObserver.hasMessageType(Message.Type.ERROR), "同名登入被拒");
            await(() -> secondObserver.countConnectionValue(false) >= 1, "同名登入失敗離線");
            check(!second.isConnected(), "同名使用者不可同時登入");

            first.disconnect();
            await(() -> server.getLoggedInCount() == 0, "第一個同名使用者釋放名稱");
            connectEventually(second, "127.0.0.1", server.getPort(), "Same Name");
            await(second::isConnected, "名稱釋放後重新登入");
            check(second.isConnected(), "登出後應允許相同名稱重新登入");
            second.disconnect();
            System.out.println("PASS [EXTRA] 同名登入拒絕與登出後名稱釋放");
        }

        try (MockTaskServer server = new MockTaskServer(MockTaskServer.Mode.STALL_STREAM_HEADER)) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Cancel Connecting");
            expectThrows(IllegalStateException.class,
                    () -> client.connect("127.0.0.1", server.getPort(), "Duplicate Connect"));
            client.disconnect();
            await(() -> observer.countConnectionValue(false) >= 1, "連線途中取消");
            Thread.sleep(900L);
            check(!client.isConnected(), "取消後不可變成已連線");
            check(observer.errorCount() == 0, "主動取消連線不應產生非預期錯誤");
            System.out.println("PASS [EXTRA] 重複 connect 防護與連線途中取消");
        }
    }

    private static void testCommandsAndObservers() throws Exception {
        final Task draft = Task.newDraft(
                "新增任務", "中文說明", "任意 負責人", LocalDate.now().plusDays(2L));
        NetworkClient offline = new NetworkClient();
        expectThrows(IllegalStateException.class, offline::requestTasks);
        expectThrows(IllegalStateException.class, () -> offline.addTask(draft));
        expectThrows(IllegalStateException.class, () -> offline.updateTask(officialTask(
                "offline", "離線", 1, Task.Status.TODO)));
        expectThrows(IllegalStateException.class, () -> offline.deleteTask("offline", 1));
        pass(17, "未連線時拒絕查詢及異動操作", true);

        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            TestObserver secondObserver = new TestObserver();
            client.addListener(observer);
            client.addListener(secondObserver);
            client.addListener(new ThrowingListener());
            client.connect("127.0.0.1", server.getPort(), "Command User");
            await(client::isConnected, "命令測試登入");
            await(() -> secondObserver.countConnectionValue(true) >= 1, "第二 Observer 連線事件");
            pass(26, "可註冊多個 Observer", secondObserver.countConnectionValue(true) == 1);
            pass(35, "個別 Observer 例外不影響其他 Observer", observer.isAllCallbacksOnEdt());

            String addId = client.addTask(draft);
            await(() -> observer.hasMessage(Message.Type.SUCCESS, addId), "新增 SUCCESS");
            await(() -> observer.latestTasks().size() == 1, "新增廣播");
            Command addCommand = latestCommand(server, Command.Type.ADD_TASK);
            pass(11, "新增命令正確傳送",
                    addCommand != null && addCommand.getTask().getVersion() == 0);
            Task versionOne = observer.latestTasks().get(0);
            pass(24, "Client 不自行增加正式 Task.version",
                    draft.getVersion() == 0 && versionOne.getVersion() == 1);

            String queryId = client.requestTasks();
            await(() -> observer.hasMessage(Message.Type.TASK_LIST, queryId), "查詢 TASK_LIST");
            pass(14, "查詢命令正確傳送",
                    server.countCommands(Command.Type.GET_TASKS) >= 2);
            pass(16, "Server 回應依 requestId 對應命令",
                    observer.hasMessage(Message.Type.TASK_LIST, queryId));

            Task edited = versionOne.withEditedContent(
                    "修改後任務", "保留原始版本", "English Assignee",
                    versionOne.getDueDate(), Task.Status.IN_PROGRESS);
            String updateId = client.updateTask(edited);
            await(() -> observer.hasMessage(Message.Type.SUCCESS, updateId), "修改 SUCCESS");
            await(() -> observer.latestTasks().size() == 1
                    && observer.latestTasks().get(0).getVersion() == 2, "修改廣播 version 2");
            Command updateCommand = latestCommand(server, Command.Type.UPDATE_TASK);
            pass(12, "修改命令保留原始版本",
                    updateCommand != null
                            && updateCommand.getExpectedVersion() == 1
                            && updateCommand.getTask().getVersion() == 1);

            String conflictId = client.updateTask(versionOne.withEditedContent(
                    "過期修改", "", "Someone", versionOne.getDueDate(), Task.Status.DONE));
            await(() -> observer.hasMessage(Message.Type.VERSION_CONFLICT, conflictId),
                    "VERSION_CONFLICT");
            pass(23, "VERSION_CONFLICT 正確通知 Observer",
                    observer.message(conflictId).getTask() != null
                            && observer.message(conflictId).getTask().getVersion() == 2);

            Task current = observer.latestTasks().get(0);
            String deleteId = client.deleteTask(current.getId(), current.getVersion());
            await(() -> observer.hasMessage(Message.Type.SUCCESS, deleteId), "刪除 SUCCESS");
            await(() -> observer.latestTasks().isEmpty(), "刪除廣播");
            Command deleteCommand = latestCommand(server, Command.Type.DELETE_TASK);
            pass(13, "刪除命令包含 ID 與原始版本",
                    deleteCommand != null
                            && current.getId().equals(deleteCommand.getTaskId())
                            && deleteCommand.getExpectedVersion() == current.getVersion());

            Set<String> requestIds = new HashSet<String>();
            requestIds.add(addId);
            requestIds.add(queryId);
            requestIds.add(updateId);
            requestIds.add(conflictId);
            requestIds.add(deleteId);
            List<String> burstIds = new ArrayList<String>();
            for (int index = 0; index < 6; index++) {
                String id = client.requestTasks();
                requestIds.add(id);
                burstIds.add(id);
            }
            for (String id : burstIds) {
                await(() -> observer.hasMessage(Message.Type.TASK_LIST, id),
                        "連續查詢回應 " + id);
            }
            pass(15, "requestId 正確且不重複", requestIds.size() == 11);
            pass(18, "多筆命令不造成串流交錯",
                    server.countCommands(Command.Type.GET_TASKS) >= 8);

            pass(29, "任務清單事件正確", observer.taskEventCount() >= 3);
            pass(30, "連線狀態事件正確", observer.countConnectionValue(true) == 1);
            pass(31, "操作結果事件正確", observer.commandEventCount() >= 10);
            pass(33, "所有 Observer 回呼均在 Swing EDT",
                    observer.isAllCallbacksOnEdt()
                            && secondObserver.isAllCallbacksOnEdt());
            boolean immutable = false;
            try {
                observer.latestTasksReference().add(draft);
            } catch (UnsupportedOperationException expected) {
                immutable = true;
            }
            pass(34, "Observer 無法修改收到的任務清單", immutable);
            pass(25, "Client 不自行修改 Server 正式清單",
                    server.getTasks().isEmpty() && observer.latestTasks().isEmpty());

            int secondCommands = secondObserver.commandEventCount();
            client.removeListener(secondObserver);
            String afterRemoval = client.requestTasks();
            await(() -> observer.hasMessage(Message.Type.TASK_LIST, afterRemoval),
                    "移除 Observer 後主 Observer 仍收到結果");
            Thread.sleep(100L);
            pass(27, "已移除 Observer 不再收到事件",
                    secondObserver.commandEventCount() == secondCommands);

            server.ignoreNextGetTasks();
            String timedOutRequestId = client.requestTasks();
            await(() -> observer.containsError("查詢請求等待 Server 回應逾時"),
                    "一般查詢逾時");
            check(client.isConnected(), "一般查詢逾時不應直接中斷健康連線");

            server.sendRawObject(Message.taskList(
                    timedOutRequestId, server.getTasks(), server.getRevision()));
            Thread.sleep(200L);
            check(client.isConnected(), "過晚回應不應中斷健康連線");

            client.disconnect();
            await(() -> !client.isConnected(), "命令測試離線");
        }
    }

    private static void testThreeClientSynchronization() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient[] clients = new NetworkClient[3];
            TestObserver[] observers = new TestObserver[3];
            for (int index = 0; index < clients.length; index++) {
                clients[index] = new NetworkClient();
                observers[index] = new TestObserver();
                clients[index].addListener(observers[index]);
                clients[index].connect(
                        "127.0.0.1", server.getPort(), "同步使用者 " + (index + 1));
            }
            await(() -> clients[0].isConnected()
                    && clients[1].isConnected()
                    && clients[2].isConnected(), "三個 Client 同時登入");
            pass(19, "三個獨立 NetworkClient 同時連線", server.getLoggedInCount() == 3);

            Task draft = Task.newDraft(
                    "多人同步", "完整清單廣播", "任意離線姓名", LocalDate.now().plusDays(3L));
            clients[0].addTask(draft);
            await(() -> observers[0].latestTasks().size() == 1
                    && observers[1].latestTasks().size() == 1
                    && observers[2].latestTasks().size() == 1, "三 Client 同步新增");
            pass(20, "一個 Client 異動後三個 Client 都收到最新清單", true);

            Task newest = officialTask("newest", "新 revision", 1, Task.Status.DONE);
            Task stale = officialTask("stale", "舊 revision", 1, Task.Status.TODO);
            server.broadcastSnapshot(Collections.singletonList(newest), 100L);
            await(() -> "新 revision".equals(observers[1].latestTasks().get(0).getTitle()),
                    "接受 revision 100");
            int eventsBeforeStale = observers[1].taskEventCount();
            server.broadcastSnapshot(Collections.singletonList(stale), 99L);
            Thread.sleep(200L);
            pass(21, "舊 revision 不覆蓋新清單",
                    "新 revision".equals(observers[1].latestTasks().get(0).getTitle())
                            && observers[1].taskEventCount() == eventsBeforeStale);

            for (NetworkClient client : clients) {
                client.disconnect();
            }
        }
    }

    private static void testInitialSynchronizationRace() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            server.setTaskListDelayMillis(350L);
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Initial Race");
            await(() -> server.getCapturedTaskListCount() >= 1, "Server 已捕捉初始 revision 0");

            Task broadcastTask = officialTask(
                    "initial-race", "廣播新資料", 1, Task.Status.IN_PROGRESS);
            server.replaceState(Collections.singletonList(broadcastTask), 5L, true);
            await(() -> observer.latestTasks().size() == 1, "初始同步期間收到廣播");
            await(client::isConnected, "舊 TASK_LIST 回覆後完成初始程序");
            pass(22, "初始同步期間的新版廣播不會被舊 TASK_LIST 覆蓋",
                    "廣播新資料".equals(observer.latestTasks().get(0).getTitle()));
            client.disconnect();
        }
    }

    private static void testUnexpectedDisconnectAndNoRetry() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Disconnect User");
            await(client::isConnected, "斷線測試登入");
            server.closeAllClientConnections();
            await(() -> observer.containsError("Server 已關閉連線")
                    || observer.containsError("Socket 連線已中斷"), "偵測 Server 關閉");
            await(() -> observer.countConnectionValue(false) >= 1, "非預期離線事件");
            pass(36, "Server 關閉時可偵測斷線", !client.isConnected());
        }

        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Unknown Result");
            await(client::isConnected, "結果不明測試登入");
            server.closeOnNextMutation();
            client.addTask(Task.newDraft(
                    "不重送", "", "Assignee", LocalDate.now().plusDays(1L)));
            await(() -> observer.containsError("結果可能不明"), "結果不明錯誤說明");
            Thread.sleep(1_200L);
            pass(43, "不自動重送結果不明的異動命令",
                    server.countCommands(Command.Type.ADD_TASK) == 1);
        }
    }

    private static void testRevisionResetAndOldSessionIsolation() throws Exception {
        final CountDownLatch edtBlocked = new CountDownLatch(1);
        final CountDownLatch releaseEdt = new CountDownLatch(1);
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                edtBlocked.countDown();
                try {
                    releaseEdt.await(4L, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        check(edtBlocked.await(1L, TimeUnit.SECONDS), "EDT 阻塞測試啟動失敗");

        NetworkClient client = new NetworkClient();
        TestObserver observer = new TestObserver();
        client.addListener(observer);
        try (MockTaskServer oldServer = new MockTaskServer()) {
            oldServer.replaceState(Collections.singletonList(
                    officialTask("old-session", "舊 Session", 1, Task.Status.TODO)), 100L, false);
            client.connect("127.0.0.1", oldServer.getPort(), "Generation User");
            await(client::isConnected, "舊 Session 網路完成");
            client.disconnect();
            await(() -> oldServer.getLoggedInCount() == 0, "舊 Session 清理");
        }

        try (MockTaskServer newServer = new MockTaskServer()) {
            newServer.replaceState(Collections.singletonList(
                    officialTask("new-session", "新 Session", 1, Task.Status.DONE)), 0L, false);
            connectEventually(client, "127.0.0.1", newServer.getPort(), "Generation User");
            await(client::isConnected, "新 Session 接受 revision 0");
            releaseEdt.countDown();
            await(() -> observer.taskEventCount() >= 1, "釋放 EDT 後新 Session 事件");
            flushEdt();

            pass(40, "重新連線後重設 revision",
                    "新 Session".equals(observer.latestTasks().get(0).getTitle()));
            pass(41, "舊 Session 不影響新 Session",
                    observer.countTaskTitle("舊 Session") == 0);
            pass(44, "舊 Session 延遲回呼不覆蓋新資料",
                    observer.countConnectionValue(true) == 1
                            && "新 Session".equals(observer.latestTasks().get(0).getTitle()));
            client.disconnect();
        } finally {
            releaseEdt.countDown();
        }
    }

    private static void testDeserializationFilter() throws Exception {
        try (MockTaskServer server = new MockTaskServer()) {
            NetworkClient client = new NetworkClient();
            TestObserver observer = new TestObserver();
            client.addListener(observer);
            client.connect("127.0.0.1", server.getPort(), "Filter User");
            await(client::isConnected, "反序列化過濾測試登入");
            try {
                server.sendRawObject(new HashMap<String, String>());
            } catch (IOException expected) {
                // Client 可能在 Server 完成 writeObject 前就拒絕型別並關閉 Socket。
            }
            await(() -> observer.containsError("接收 Server 資料失敗")
                    || observer.containsError("不符合通訊協定"), "非法物件被拒絕");
            check(!client.isConnected(), "非法物件應結束連線");
        }
    }

    private static void testThreadCleanup() throws Exception {
        await(() -> countClientSessionThreads() == 0, "Client Session 背景執行緒清理");
        pass(42, "重複連線及斷線不累積 Session 背景執行緒",
                countClientSessionThreads() == 0);
    }

    private static boolean containsLoginUsername(MockTaskServer server, String username) {
        for (Command command : server.getReceivedCommands()) {
            if (command.getType() == Command.Type.LOGIN
                    && username.equals(command.getUsername())) {
                return true;
            }
        }
        return false;
    }

    private static Command latestCommand(MockTaskServer server, Command.Type type) {
        List<Command> commands = server.getReceivedCommands();
        for (int index = commands.size() - 1; index >= 0; index--) {
            if (commands.get(index).getType() == type) {
                return commands.get(index);
            }
        }
        return null;
    }

    private static Task officialTask(
            String id,
            String title,
            int version,
            Task.Status status) {
        LocalDateTime timestamp = LocalDateTime.of(2026, 12, 9, 12, 0);
        return new Task(
                id,
                title,
                "測試說明",
                "任意負責人",
                LocalDate.of(2026, 12, 18),
                status,
                version,
                "建立者",
                timestamp,
                "修改者",
                timestamp);
    }

    private static int findUnusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void connectEventually(
            NetworkClient client,
            String host,
            int port,
            String username) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (true) {
            try {
                client.connect(host, port, username);
                return;
            } catch (IllegalStateException exception) {
                if (System.nanoTime() >= deadline) {
                    throw exception;
                }
                Thread.sleep(20L);
            }
        }
    }

    private static int countClientSessionThreads() {
        int count = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            String name = thread.getName();
            if (thread.isAlive()
                    && (name.startsWith("NetworkClient-sender-")
                            || name.startsWith("NetworkClient-receiver-"))) {
                count++;
            }
        }
        return count;
    }

    private static void pass(int number, String description, boolean condition) {
        check(condition, "驗收失敗 [" + number + "] " + description);
        PASSED_REQUIREMENTS.add(Integer.valueOf(number));
        System.out.printf("PASS [%02d] %s%n", Integer.valueOf(number), description);
    }

    private static void await(BooleanSupplier condition, String description) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("等待逾時：" + description);
            }
            Thread.sleep(10L);
        }
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                // 等待先前排入 EDT 的事件完成。
            }
        });
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void expectThrows(
            Class<? extends Throwable> expected,
            ThrowingRunnable action) throws Exception {
        assertions++;
        try {
            action.run();
        } catch (Throwable actual) {
            if (expected.isInstance(actual)) {
                return;
            }
            throw new AssertionError("預期 " + expected.getName() + "，實際為 " + actual, actual);
        }
        throw new AssertionError("預期拋出 " + expected.getName());
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class ThrowingListener implements TaskEventListener {
        @Override
        public void onTasksUpdated(List<Task> tasks) {
            throw new IllegalStateException("測試 Observer 例外");
        }

        @Override
        public void onConnectionChanged(boolean connected) {
            throw new IllegalStateException("測試 Observer 例外");
        }

        @Override
        public void onCommandResult(Message message) {
            throw new IllegalStateException("測試 Observer 例外");
        }

        @Override
        public void onError(String message) {
            throw new IllegalStateException("測試 Observer 例外");
        }
    }

    private static final class TestObserver implements TaskEventListener {
        private final CopyOnWriteArrayList<List<Task>> taskEvents =
                new CopyOnWriteArrayList<List<Task>>();
        private final CopyOnWriteArrayList<Boolean> connectionEvents =
                new CopyOnWriteArrayList<Boolean>();
        private final CopyOnWriteArrayList<Message> commandEvents =
                new CopyOnWriteArrayList<Message>();
        private final CopyOnWriteArrayList<String> errors =
                new CopyOnWriteArrayList<String>();
        private final AtomicBoolean allCallbacksOnEdt = new AtomicBoolean(true);

        @Override
        public void onTasksUpdated(List<Task> tasks) {
            recordThread();
            taskEvents.add(tasks);
        }

        @Override
        public void onConnectionChanged(boolean connected) {
            recordThread();
            connectionEvents.add(Boolean.valueOf(connected));
        }

        @Override
        public void onCommandResult(Message message) {
            recordThread();
            commandEvents.add(message);
        }

        @Override
        public void onError(String message) {
            recordThread();
            errors.add(message);
        }

        private void recordThread() {
            if (!SwingUtilities.isEventDispatchThread()) {
                allCallbacksOnEdt.set(false);
            }
        }

        private boolean isAllCallbacksOnEdt() {
            return allCallbacksOnEdt.get();
        }

        private int taskEventCount() {
            return taskEvents.size();
        }

        private int commandEventCount() {
            return commandEvents.size();
        }

        private int errorCount() {
            return errors.size();
        }

        private int countConnectionValue(boolean value) {
            int count = 0;
            for (Boolean event : connectionEvents) {
                if (event.booleanValue() == value) {
                    count++;
                }
            }
            return count;
        }

        private boolean hasMessageType(Message.Type type) {
            for (Message message : commandEvents) {
                if (message.getType() == type) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasMessage(Message.Type type, String requestId) {
            Message message = message(requestId);
            return message != null && message.getType() == type;
        }

        private Message message(String requestId) {
            for (Message message : commandEvents) {
                if (requestId.equals(message.getRequestId())) {
                    return message;
                }
            }
            return null;
        }

        private boolean containsError(String text) {
            for (String error : errors) {
                if (error != null && error.contains(text)) {
                    return true;
                }
            }
            return false;
        }

        private List<Task> latestTasks() {
            if (taskEvents.isEmpty()) {
                return Collections.emptyList();
            }
            return taskEvents.get(taskEvents.size() - 1);
        }

        private List<Task> latestTasksReference() {
            return latestTasks();
        }

        private int countTaskTitle(String title) {
            int count = 0;
            for (List<Task> snapshot : taskEvents) {
                for (Task task : snapshot) {
                    if (title.equals(task.getTitle())) {
                        count++;
                    }
                }
            }
            return count;
        }
    }
}
