package server;

import shared.Command;
import shared.Message;
import shared.Task;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 處理任務的新增、修改、刪除、查詢、反序列化驗證與樂觀鎖版本控制。
 */
public class TaskService {
    private final TaskStorage storage;
    private final Map<String, Task> taskMap = new LinkedHashMap<>();
    private long revision = 0L;
    private int nextIdSequence = 1;

    public TaskService(TaskStorage storage) throws IOException, ClassNotFoundException {
        this.storage = storage;
        List<Task> loaded = storage.loadTasks();
        int maxId = 0;
        for (Task task : loaded) {
            if (task != null && task.getId() != null) {
                taskMap.put(task.getId(), task);
                try {
                    int numericId = Integer.parseInt(task.getId());
                    if (numericId > maxId) {
                        maxId = numericId;
                    }
                } catch (NumberFormatException ignored) {
                    // 非純數字編號則略過最大值推算
                }
            }
        }
        this.nextIdSequence = maxId + 1;
    }

    /**
     * 取得目前清單快照與修訂序號，回應 GET_TASKS。
     */
    public synchronized Message getTasks(String requestId) {
        return Message.taskList(requestId, getSnapshotInternal(), revision);
    }

    /**
     * 取得目前所有任務的不可變快照（供廣播使用）。
     */
    public synchronized List<Task> getTaskSnapshot() {
        return getSnapshotInternal();
    }

    /**
     * 取得目前全域修訂序號（供廣播使用）。
     */
    public synchronized long getRevision() {
        return revision;
    }

    /**
     * 新增任務：忽略 Client 傳入的 ID、建立/修改者、時間與版本，統一由 Server 產生。
     */
    public synchronized Message addTask(Command cmd, String operatorUsername) {
        String requestId = cmd.getRequestId();
        Task draft = cmd.getTask();
        if (draft == null) {
            return Message.error(requestId, "新增失敗：缺少任務資料。");
        }
        if (draft.getVersion() != 0) {
            return Message.error(requestId, "新增失敗：任務草稿版本必須為 0。");
        }

        String generatedId = String.format("%03d", nextIdSequence);
        LocalDateTime now = LocalDateTime.now();

        Task officialTask;
        try {
            // 重新呼叫 Task 建構子以防範反序列化繞過驗證，並強制寫入 Server 正式欄位
            officialTask = new Task(
                    generatedId,
                    draft.getTitle(),
                    draft.getDescription(),
                    draft.getAssignee(),
                    draft.getDueDate(),
                    draft.getStatus() != null ? draft.getStatus() : Task.Status.TODO,
                    1,
                    operatorUsername,
                    now,
                    operatorUsername,
                    now
            );
        } catch (IllegalArgumentException e) {
            return Message.error(requestId, "新增失敗：" + e.getMessage());
        }

        taskMap.put(generatedId, officialTask);
        nextIdSequence++;
        revision++;

        try {
            storage.saveTasks(getSnapshotInternal());
            return Message.success(requestId, "任務 " + generatedId + " 已新增成功。");
        } catch (IOException e) {
            // 存檔失敗時回滾記憶體狀態
            taskMap.remove(generatedId);
            nextIdSequence--;
            revision--;
            return Message.error(requestId, "檔案保存失敗，任務未建立：" + e.getMessage());
        }
    }

    /**
     * 修改任務：比對版本號，通過後遞增版本並更新最後修改者與時間。
     */
    public synchronized Message updateTask(Command cmd, String operatorUsername) {
        String requestId = cmd.getRequestId();
        Task incoming = cmd.getTask();
        if (incoming == null || incoming.getId() == null || incoming.getId().trim().isEmpty()) {
            return Message.error(requestId, "修改失敗：缺少有效的任務編號。");
        }

        String id = incoming.getId().trim();
        int expectedVersion = cmd.getExpectedVersion();
        if (expectedVersion < 1 || incoming.getVersion() != expectedVersion) {
            return Message.error(requestId, "修改失敗：無效的版本編號。");
        }

        Task existing = taskMap.get(id);
        if (existing == null) {
            return Message.versionConflict(
                    requestId,
                    "修改失敗：任務 " + id + " 已被其他成員刪除。",
                    null
            );
        }

        if (existing.getVersion() != expectedVersion) {
            return Message.versionConflict(
                    requestId,
                    "版本衝突：任務 " + id + " 已被「" + existing.getUpdatedBy() + "」修改，請重新載入後再試。",
                    existing
            );
        }

        LocalDateTime now = LocalDateTime.now();
        Task updatedTask;
        try {
            // 保留原始 createdBy 與 createdAt，僅更新可編輯欄位、遞增 version 與更新修改者資訊
            updatedTask = new Task(
                    existing.getId(),
                    incoming.getTitle(),
                    incoming.getDescription(),
                    incoming.getAssignee(),
                    incoming.getDueDate(),
                    incoming.getStatus(),
                    existing.getVersion() + 1,
                    existing.getCreatedBy(),
                    existing.getCreatedAt(),
                    operatorUsername,
                    now
            );
        } catch (IllegalArgumentException e) {
            return Message.error(requestId, "修改失敗：" + e.getMessage());
        }

        taskMap.put(id, updatedTask);
        revision++;

        try {
            storage.saveTasks(getSnapshotInternal());
            return Message.success(requestId, "任務 " + id + " 已更新成功。");
        } catch (IOException e) {
            // 存檔失敗時回滾
            taskMap.put(id, existing);
            revision--;
            return Message.error(requestId, "檔案保存失敗，修改未生效：" + e.getMessage());
        }
    }

    /**
     * 刪除任務：比對版本號後移除任務。
     */
    public synchronized Message deleteTask(Command cmd, String operatorUsername) {
        String requestId = cmd.getRequestId();
        String rawId = cmd.getTaskId();
        if (rawId == null || rawId.trim().isEmpty()) {
            return Message.error(requestId, "刪除失敗：缺少任務編號。");
        }

        String id = rawId.trim();
        int expectedVersion = cmd.getExpectedVersion();
        if (expectedVersion < 1) {
            return Message.error(requestId, "刪除失敗：無效的版本編號。");
        }

        Task existing = taskMap.get(id);
        if (existing == null) {
            return Message.versionConflict(
                    requestId,
                    "刪除失敗：任務 " + id + " 不存在或已被其他成員刪除。",
                    null
            );
        }

        if (existing.getVersion() != expectedVersion) {
            return Message.versionConflict(
                    requestId,
                    "版本衝突：任務 " + id + " 已被「" + existing.getUpdatedBy() + "」修改，請確認最新內容後再刪除。",
                    existing
            );
        }

        taskMap.remove(id);
        revision++;

        try {
            storage.saveTasks(getSnapshotInternal());
            return Message.success(requestId, "任務 " + id + " 已刪除。");
        } catch (IOException e) {
            // 存檔失敗時回滾
            taskMap.put(id, existing);
            revision--;
            return Message.error(requestId, "檔案保存失敗，刪除未生效：" + e.getMessage());
        }
    }

    private List<Task> getSnapshotInternal() {
        return new ArrayList<>(taskMap.values());
    }
}
