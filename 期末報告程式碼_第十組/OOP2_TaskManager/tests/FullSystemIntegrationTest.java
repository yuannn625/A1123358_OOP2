package tests;

import client.NetworkClient;
import client.TaskEventListener;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import server.CommandDispatcher;
import server.CommandExecutionResult;
import server.TaskServer;
import server.TaskService;
import server.TaskStorage;
import shared.Command;
import shared.Message;
import shared.Task;

/** 使用正式 TaskServer 與正式 NetworkClient 的端對端整合測試。 */
public final class FullSystemIntegrationTest {
    private static final long WAIT_MILLIS = 8_000L;
    private static int assertions;

    private FullSystemIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
        Path temporaryDirectory = Files.createTempDirectory("oop2-taskmanager-integration-");
        try {
            runNetworkScenario(temporaryDirectory.resolve("tasks.dat"));
            testCommandPatternAndSaveRollback(temporaryDirectory.resolve("rollback.dat"));
            testCorruptedStorageIsRejected(temporaryDirectory.resolve("corrupt.dat"));
            System.out.println("FULL_SYSTEM_INTEGRATION_PASSED");
            System.out.println("TOTAL_ASSERTIONS=" + assertions);
            System.out.println("TEMP_DATA_ISOLATED=true");
        } finally {
            deleteTemporaryTree(temporaryDirectory);
        }
    }

    private static void runNetworkScenario(Path dataFile) throws Exception {
        TaskService service = new TaskService(new TaskStorage(dataFile.toString()));
        RunningServer running = startServer(service);
        NetworkClient clientA = new NetworkClient();
        NetworkClient clientB = new NetworkClient();
        NetworkClient clientC = new NetworkClient();
        RecordingObserver observerA = new RecordingObserver();
        RecordingObserver observerB = new RecordingObserver();
        RecordingObserver observerC = new RecordingObserver();
        clientA.addListener(observerA);
        clientB.addListener(observerB);
        clientC.addListener(observerC);

        try {
            clientA.connect("127.0.0.1", running.port, "中文 使用者");
            clientB.connect("127.0.0.1", running.port, "English User");
            clientC.connect("127.0.0.1", running.port, "Third User");
            await(() -> clientA.isConnected() && clientB.isConnected() && clientC.isConnected(),
                    "三個正式 Client 登入");
            check(running.server.getOnlineUserCount() == 3, "Server 動態管理三位登入使用者");
            check(observerA.allCallbacksOnEdt() && observerB.allCallbacksOnEdt()
                    && observerC.allCallbacksOnEdt(), "Observer 回呼均在 EDT");

            NetworkClient duplicate = new NetworkClient();
            RecordingObserver duplicateObserver = new RecordingObserver();
            duplicate.addListener(duplicateObserver);
            duplicate.connect("127.0.0.1", running.port, "english user");
            await(() -> duplicateObserver.hasType(Message.Type.ERROR), "英文同名登入拒絕");
            await(() -> duplicateObserver.disconnectedCount() > 0, "重複登入連線釋放");
            check(!duplicate.isConnected(), "英文姓名採不分大小寫的同名判斷");
            duplicate.disconnect();

            Task draft = Task.newDraft(
                    "正式新增", "端對端中文內容", "任意 負責人", LocalDate.now().plusDays(5));
            String addRequest = clientA.addTask(draft);
            await(() -> observerA.hasResponse(addRequest, Message.Type.SUCCESS), "新增成功回應");
            await(() -> allHaveSize(observerA, observerB, observerC, 1), "新增廣播至三 Client");
            Task created = observerA.latestTasks().get(0);
            UUID.fromString(created.getId());
            check(created.getVersion() == 1, "新任務 version 為 1");
            check(created.getStatus() == Task.Status.TODO, "新任務狀態由 Server 強制 TODO");
            check("中文 使用者".equals(created.getCreatedBy())
                    && "中文 使用者".equals(created.getUpdatedBy()), "建立稽核欄位來自連線身分");
            check("任意 負責人".equals(created.getAssignee()), "負責人可為任意非空白姓名");

            String addB = clientB.addTask(Task.newDraft(
                    "並行 B", "", "B Owner", LocalDate.now().plusDays(2)));
            String addC = clientC.addTask(Task.newDraft(
                    "並行 C", "", "C Owner", LocalDate.now().plusDays(3)));
            await(() -> observerB.hasResponse(addB, Message.Type.SUCCESS), "B 新增成功");
            await(() -> observerC.hasResponse(addC, Message.Type.SUCCESS), "C 新增成功");
            await(() -> allHaveSize(observerA, observerB, observerC, 3), "多人新增不遺失資料");
            check(observerA.uniqueIdCount() == 3, "正式 UUID 不重複");

            Task staleVersion = findById(observerC.latestTasks(), created.getId());
            Task edited = created.withEditedContent(
                    "正式修改", "已由 B 修改", "English User",
                    created.getDueDate().plusDays(1), Task.Status.IN_PROGRESS);
            String updateRequest = clientB.updateTask(edited);
            await(() -> observerB.hasResponse(updateRequest, Message.Type.SUCCESS), "修改成功回應");
            await(() -> allHaveVersion(observerA, observerB, observerC, created.getId(), 2),
                    "修改後三 Client 收到 version 2");
            Task versionTwo = findById(observerA.latestTasks(), created.getId());
            check("中文 使用者".equals(versionTwo.getCreatedBy()), "修改保留 createdBy");
            check("English User".equals(versionTwo.getUpdatedBy()), "修改者來自 B 連線身分");
            check(versionTwo.getStatus() == Task.Status.IN_PROGRESS, "狀態修改成功");

            String conflictRequest = clientC.updateTask(staleVersion.withEditedContent(
                    "過期修改", "", "Third User", staleVersion.getDueDate(), Task.Status.DONE));
            await(() -> observerC.hasResponse(conflictRequest, Message.Type.VERSION_CONFLICT),
                    "舊版本修改發生衝突");
            check(findById(observerC.latestTasks(), created.getId()).getVersion() == 2,
                    "Client 未自行覆蓋衝突版本");

            String staleDelete = clientC.deleteTask(created.getId(), 1);
            await(() -> observerC.hasResponse(staleDelete, Message.Type.VERSION_CONFLICT),
                    "舊版本刪除遭拒絕");
            String deleteRequest = clientC.deleteTask(created.getId(), versionTwo.getVersion());
            await(() -> observerC.hasResponse(deleteRequest, Message.Type.SUCCESS), "正確版本刪除成功");
            await(() -> allHaveSize(observerA, observerB, observerC, 2), "刪除廣播至三 Client");

            Task taskKeptForRestart = observerA.latestTasks().get(0);
            Task editedBeforeRestart = taskKeptForRestart.withEditedContent(
                    taskKeptForRestart.getTitle(), "重啟版本測試", taskKeptForRestart.getAssignee(),
                    taskKeptForRestart.getDueDate(), Task.Status.DONE);
            String persistenceUpdate = clientA.updateTask(editedBeforeRestart);
            await(() -> observerA.hasResponse(persistenceUpdate, Message.Type.SUCCESS),
                    "重啟前建立 version 2 任務");
            await(() -> allHaveVersion(observerA, observerB, observerC,
                    taskKeptForRestart.getId(), 2), "version 2 同步完成後再關閉 Server");

            long revision = service.getSnapshot().getRevision();
            check(revision == 6L, "每次成功異動均使 revision 增加 1");
        } finally {
            clientA.disconnect();
            clientB.disconnect();
            clientC.disconnect();
            await(() -> running.server.getOnlineUserCount() == 0, "登出釋放所有姓名");
            running.stop();
        }

        TaskService reloadedService = new TaskService(new TaskStorage(dataFile.toString()));
        List<Task> persisted = reloadedService.getSnapshot().getTasks();
        check(persisted.size() == 2, "Server 重啟後還原任務資料");
        check(persisted.stream().anyMatch(task -> task.getVersion() == 2),
                "重啟後保留修改過的 Task version 2");

        RunningServer restarted = startServer(reloadedService);
        NetworkClient reconnectClient = new NetworkClient();
        RecordingObserver reconnectObserver = new RecordingObserver();
        reconnectClient.addListener(reconnectObserver);
        try {
            reconnectClient.connect("127.0.0.1", restarted.port, "中文 使用者");
            await(reconnectClient::isConnected, "重啟後重新連線");
            await(() -> reconnectObserver.latestTasks().size() == 2, "重連後重新取得完整清單");
            check(true, "登出後相同姓名可重新登入");
            restarted.server.shutdown();
            await(() -> !reconnectClient.isConnected(), "Server 關閉時 Client 偵測斷線");
            await(() -> reconnectObserver.errorCount() > 0, "非預期斷線提供錯誤通知");
        } finally {
            reconnectClient.disconnect();
            restarted.stop();
        }
    }

    private static void testCommandPatternAndSaveRollback(Path dataFile) throws Exception {
        TaskService service = new TaskService(new TaskStorage(dataFile.toString()));
        CommandDispatcher dispatcher = new CommandDispatcher(service);
        Command add = Command.addTask(Task.newDraft(
                "Command Pattern", "", "Receiver", LocalDate.now().plusDays(1)));
        CommandExecutionResult result = dispatcher.dispatch(add, "Invoker User");
        check(result.getResponse().getType() == Message.Type.SUCCESS && result.shouldBroadcast(),
                "Invoker 建立 Concrete Command 並由 Receiver 執行新增");

        FailingTaskStorage failingStorage = new FailingTaskStorage(
                dataFile.resolveSibling("never-written.dat").toString());
        TaskService failingService = new TaskService(failingStorage);
        CommandDispatcher failingDispatcher = new CommandDispatcher(failingService);
        CommandExecutionResult failed = failingDispatcher.dispatch(Command.addTask(Task.newDraft(
                "保存失敗", "", "Owner", LocalDate.now().plusDays(1))), "User");
        check(failed.getResponse().getType() == Message.Type.ERROR, "保存失敗回傳 ERROR");
        check(failingService.getSnapshot().getTasks().isEmpty()
                && failingService.getSnapshot().getRevision() == 0L,
                "保存失敗時記憶體資料與 revision 均回滾");
    }

    private static void testCorruptedStorageIsRejected(Path dataFile) throws Exception {
        try (ObjectOutputStream output = new ObjectOutputStream(Files.newOutputStream(dataFile))) {
            output.writeObject("不是任務清單");
        }
        boolean rejected = false;
        try {
            new TaskStorage(dataFile.toString()).loadTasks();
        } catch (IOException exception) {
            rejected = true;
        }
        check(rejected, "損壞或錯誤格式資料不會被靜默當成空清單");
    }

    private static RunningServer startServer(TaskService service) throws Exception {
        TaskServer server = new TaskServer(0, service);
        Thread thread = new Thread(server::start, "full-system-test-server");
        thread.start();
        await(() -> server.getBoundPort() > 0, "正式 Server 綁定測試 Port");
        return new RunningServer(server, thread, server.getBoundPort());
    }

    private static boolean allHaveSize(
            RecordingObserver a, RecordingObserver b, RecordingObserver c, int size) {
        return a.latestTasks().size() == size
                && b.latestTasks().size() == size
                && c.latestTasks().size() == size;
    }

    private static boolean allHaveVersion(
            RecordingObserver a, RecordingObserver b, RecordingObserver c,
            String taskId, int version) {
        return hasVersion(a.latestTasks(), taskId, version)
                && hasVersion(b.latestTasks(), taskId, version)
                && hasVersion(c.latestTasks(), taskId, version);
    }

    private static boolean hasVersion(List<Task> tasks, String id, int version) {
        Task task = findById(tasks, id);
        return task != null && task.getVersion() == version;
    }

    private static Task findById(List<Task> tasks, String id) {
        for (Task task : tasks) {
            if (task.getId().equals(id)) {
                return task;
            }
        }
        return null;
    }

    private static void await(BooleanSupplier condition, String description) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20L);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError("等待逾時：" + description);
        }
        assertions++;
        System.out.println("PASS: " + description);
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
        assertions++;
        System.out.println("PASS: " + description);
    }

    private static void deleteTemporaryTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        List<Path> paths = new ArrayList<Path>();
        try (java.util.stream.Stream<Path> stream = Files.walk(root)) {
            stream.forEach(paths::add);
        }
        Collections.sort(paths, Collections.reverseOrder());
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
    }

    private static final class RunningServer {
        private final TaskServer server;
        private final Thread thread;
        private final int port;

        private RunningServer(TaskServer server, Thread thread, int port) {
            this.server = server;
            this.thread = thread;
            this.port = port;
        }

        private void stop() throws InterruptedException {
            server.shutdown();
            thread.join(3_000L);
            check(!thread.isAlive(), "正式 Server 可解除 accept 並停止");
        }
    }

    private static final class RecordingObserver implements TaskEventListener {
        private final CopyOnWriteArrayList<Message> messages =
                new CopyOnWriteArrayList<Message>();
        private final CopyOnWriteArrayList<Boolean> connections =
                new CopyOnWriteArrayList<Boolean>();
        private final CopyOnWriteArrayList<String> errors =
                new CopyOnWriteArrayList<String>();
        private volatile List<Task> latestTasks = List.of();
        private volatile boolean allCallbacksOnEdt = true;

        @Override
        public void onTasksUpdated(List<Task> tasks) {
            recordThread();
            latestTasks = new ArrayList<Task>(tasks);
        }

        @Override
        public void onConnectionChanged(boolean connected) {
            recordThread();
            connections.add(Boolean.valueOf(connected));
        }

        @Override
        public void onCommandResult(Message message) {
            recordThread();
            messages.add(message);
        }

        @Override
        public void onError(String message) {
            recordThread();
            errors.add(message);
        }

        private void recordThread() {
            allCallbacksOnEdt &= SwingUtilities.isEventDispatchThread();
        }

        private List<Task> latestTasks() {
            return new ArrayList<Task>(latestTasks);
        }

        private boolean hasType(Message.Type type) {
            return messages.stream().anyMatch(message -> message.getType() == type);
        }

        private boolean hasResponse(String requestId, Message.Type type) {
            return messages.stream().anyMatch(message -> type == message.getType()
                    && requestId.equals(message.getRequestId()));
        }

        private int disconnectedCount() {
            return (int) connections.stream().filter(value -> !value.booleanValue()).count();
        }

        private int errorCount() {
            return errors.size();
        }

        private boolean allCallbacksOnEdt() {
            return allCallbacksOnEdt;
        }

        private int uniqueIdCount() {
            return (int) latestTasks.stream().map(Task::getId).distinct().count();
        }
    }

    private static final class FailingTaskStorage extends TaskStorage {
        private FailingTaskStorage(String filePath) {
            super(filePath);
        }

        @Override
        public synchronized void saveTasks(List<Task> tasks) throws IOException {
            throw new IOException("測試用保存失敗");
        }
    }
}
