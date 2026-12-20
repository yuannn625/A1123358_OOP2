package server;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import shared.Command;
import shared.Message;
import shared.Task;

/**
 * 【設計模式一：Command Pattern】【Receiver】
 *
 * <p>實際執行任務查詢、新增、修改、刪除、版本控制及永久保存。所有公開執行
 * 方法均同步，保存成功後才提交記憶體狀態與增加 revision。</p>
 */
public class TaskService {
    private final TaskStorage storage;
    private final Map<String, Task> taskMap = new LinkedHashMap<String, Task>();
    private long revision;

    public TaskService(TaskStorage storage) throws IOException, ClassNotFoundException {
        if (storage == null) {
            throw new IllegalArgumentException("storage 不可為 null");
        }
        this.storage = storage;
        for (Task task : storage.loadTasks()) {
            validateFormalTask(task);
            if (taskMap.put(task.getId(), task) != null) {
                throw new IOException("載入資料包含重複 ID：" + task.getId());
            }
        }
    }

    /** 由 GetTasksCommand 呼叫，建立 requestId 對應的一致清單回應。 */
    public synchronized CommandExecutionResult executeGetTasks(Command request) {
        TaskSnapshot snapshot = snapshotInternal();
        Message response = Message.taskList(
                request.getRequestId(),
                snapshot.getTasks(),
                snapshot.getRevision());
        return CommandExecutionResult.responseOnly(response);
    }

    /** 由 AddTaskCommand 呼叫，Server 強制產生 UUID、TODO、version 1 與稽核欄位。 */
    public synchronized CommandExecutionResult executeAddTask(
            Command request,
            String operatorUsername) {
        String requestId = request.getRequestId();
        Task draft = request.getTask();
        String operator;
        try {
            operator = requireOperator(operatorUsername);
        } catch (IllegalArgumentException exception) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "新增失敗：" + exception.getMessage()));
        }
        if (draft == null || draft.getVersion() != 0) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "新增失敗：必須提供 version 0 的任務草稿。"));
        }

        String generatedId;
        do {
            generatedId = UUID.randomUUID().toString();
        } while (taskMap.containsKey(generatedId));

        LocalDateTime now = LocalDateTime.now();
        Task official;
        try {
            official = new Task(
                    generatedId,
                    draft.getTitle(),
                    draft.getDescription(),
                    draft.getAssignee(),
                    draft.getDueDate(),
                    Task.Status.TODO,
                    1,
                    operator,
                    now,
                    operator,
                    now);
        } catch (IllegalArgumentException exception) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "新增失敗：" + exception.getMessage()));
        }

        LinkedHashMap<String, Task> candidate =
                new LinkedHashMap<String, Task>(taskMap);
        candidate.put(generatedId, official);
        try {
            storage.saveTasks(new ArrayList<Task>(candidate.values()));
        } catch (IOException exception) {
            return CommandExecutionResult.responseOnly(Message.error(
                    requestId,
                    "檔案保存失敗，任務未建立：" + exception.getMessage()));
        }

        commit(candidate);
        return CommandExecutionResult.withBroadcast(
                Message.success(requestId, "任務已新增成功。"),
                snapshotInternal());
    }

    /** 由 UpdateTaskCommand 呼叫，執行樂觀鎖檢查並保留原始建立資訊。 */
    public synchronized CommandExecutionResult executeUpdateTask(
            Command request,
            String operatorUsername) {
        String requestId = request.getRequestId();
        Task incoming = request.getTask();
        String operator;
        try {
            operator = requireOperator(operatorUsername);
        } catch (IllegalArgumentException exception) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "修改失敗：" + exception.getMessage()));
        }
        if (incoming == null
                || incoming.getId() == null
                || incoming.getId().trim().isEmpty()
                || incoming.getVersion() < 1
                || incoming.getVersion() != request.getExpectedVersion()) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "修改失敗：正式任務 ID 或版本不合法。"));
        }

        String id = incoming.getId().trim();
        Task existing = taskMap.get(id);
        if (existing == null) {
            return CommandExecutionResult.responseOnly(Message.versionConflict(
                    requestId,
                    "修改失敗：任務已被其他使用者刪除。",
                    null));
        }
        if (existing.getVersion() != request.getExpectedVersion()) {
            return CommandExecutionResult.responseOnly(Message.versionConflict(
                    requestId,
                    "版本衝突：任務已有較新版本，請重新確認內容。",
                    existing));
        }

        Task updated;
        try {
            updated = new Task(
                    existing.getId(),
                    incoming.getTitle(),
                    incoming.getDescription(),
                    incoming.getAssignee(),
                    incoming.getDueDate(),
                    incoming.getStatus(),
                    existing.getVersion() + 1,
                    existing.getCreatedBy(),
                    existing.getCreatedAt(),
                    operator,
                    LocalDateTime.now());
        } catch (IllegalArgumentException exception) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "修改失敗：" + exception.getMessage()));
        }

        LinkedHashMap<String, Task> candidate =
                new LinkedHashMap<String, Task>(taskMap);
        candidate.put(id, updated);
        try {
            storage.saveTasks(new ArrayList<Task>(candidate.values()));
        } catch (IOException exception) {
            return CommandExecutionResult.responseOnly(Message.error(
                    requestId,
                    "檔案保存失敗，修改未生效：" + exception.getMessage()));
        }

        commit(candidate);
        return CommandExecutionResult.withBroadcast(
                Message.success(requestId, "任務已更新成功。"),
                snapshotInternal());
    }

    /** 由 DeleteTaskCommand 呼叫，版本一致且保存成功後才正式移除。 */
    public synchronized CommandExecutionResult executeDeleteTask(
            Command request,
            String operatorUsername) {
        String requestId = request.getRequestId();
        try {
            requireOperator(operatorUsername);
        } catch (IllegalArgumentException exception) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "刪除失敗：" + exception.getMessage()));
        }
        String rawId = request.getTaskId();
        if (rawId == null || rawId.trim().isEmpty() || request.getExpectedVersion() < 1) {
            return CommandExecutionResult.responseOnly(
                    Message.error(requestId, "刪除失敗：任務 ID 或版本不合法。"));
        }

        String id = rawId.trim();
        Task existing = taskMap.get(id);
        if (existing == null) {
            return CommandExecutionResult.responseOnly(Message.versionConflict(
                    requestId,
                    "刪除失敗：任務不存在或已被刪除。",
                    null));
        }
        if (existing.getVersion() != request.getExpectedVersion()) {
            return CommandExecutionResult.responseOnly(Message.versionConflict(
                    requestId,
                    "版本衝突：任務已有較新版本，請確認後再刪除。",
                    existing));
        }

        LinkedHashMap<String, Task> candidate =
                new LinkedHashMap<String, Task>(taskMap);
        candidate.remove(id);
        try {
            storage.saveTasks(new ArrayList<Task>(candidate.values()));
        } catch (IOException exception) {
            return CommandExecutionResult.responseOnly(Message.error(
                    requestId,
                    "檔案保存失敗，刪除未生效：" + exception.getMessage()));
        }

        commit(candidate);
        return CommandExecutionResult.withBroadcast(
                Message.success(requestId, "任務已刪除。"),
                snapshotInternal());
    }

    /** 在同一把資料鎖下取得清單與 revision 的一致快照。 */
    public synchronized TaskSnapshot getSnapshot() {
        return snapshotInternal();
    }

    /** 保留組員原始查詢能力；廣播應優先使用 getSnapshot()。 */
    public synchronized List<Task> getTaskSnapshot() {
        return snapshotInternal().getTasks();
    }

    /** 保留組員原始查詢能力；廣播應優先使用 getSnapshot()。 */
    public synchronized long getRevision() {
        return revision;
    }

    private void commit(LinkedHashMap<String, Task> candidate) {
        taskMap.clear();
        taskMap.putAll(candidate);
        revision++;
    }

    private TaskSnapshot snapshotInternal() {
        return new TaskSnapshot(new ArrayList<Task>(taskMap.values()), revision);
    }

    private static String requireOperator(String operatorUsername) {
        if (operatorUsername == null || operatorUsername.trim().isEmpty()) {
            throw new IllegalArgumentException("目前連線沒有有效登入身分");
        }
        return operatorUsername.trim();
    }

    private static void validateFormalTask(Task task) throws IOException {
        if (task == null || task.getVersion() < 1) {
            throw new IOException("正式任務 version 必須大於等於 1");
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
        } catch (IllegalArgumentException exception) {
            throw new IOException("載入的正式任務不合法：" + exception.getMessage(), exception);
        }
    }

    /** 任務清單與 revision 的不可變一致快照。 */
    public static final class TaskSnapshot {
        private final List<Task> tasks;
        private final long revision;

        private TaskSnapshot(List<Task> tasks, long revision) {
            this.tasks = Collections.unmodifiableList(new ArrayList<Task>(tasks));
            this.revision = revision;
        }

        public List<Task> getTasks() {
            return tasks;
        }

        public long getRevision() {
            return revision;
        }
    }
}
