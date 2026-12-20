package shared;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 定義 Server 傳送給 Client 的標準回應與同步通知。
 *
 * <p>任務清單會在建立 Message 時製作不可修改的快照，避免 Server 內部清單的
 * 後續變動影響已建立的訊息。</p>
 */
public final class Message implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Server 可傳送的訊息類型。 */
    public enum Type {
        LOGIN_SUCCESS,
        SUCCESS,
        ERROR,
        TASK_LIST,
        TASK_UPDATED,
        VERSION_CONFLICT
    }

    private final Type type;
    private final String requestId;
    private final String message;
    private final ArrayList<Task> tasks;
    private final Task task;
    private final long revision;

    private Message(
            Type type,
            String requestId,
            String message,
            List<Task> tasks,
            Task task,
            long revision) {
        this.type = requireNonNull(type, "type");
        this.message = requireNonBlank(message, "message");

        switch (type) {
            case TASK_UPDATED:
                if (requestId != null) {
                    throw new IllegalArgumentException("TASK_UPDATED 不可綁定 requestId");
                }
                requireNonNegativeRevision(revision);
                this.requestId = null;
                this.tasks = immutableTaskSnapshot(tasks);
                this.task = null;
                this.revision = revision;
                break;
            case TASK_LIST:
                requireNonNegativeRevision(revision);
                this.requestId = requireNonBlank(requestId, "requestId");
                this.tasks = immutableTaskSnapshot(tasks);
                this.task = null;
                this.revision = revision;
                break;
            case VERSION_CONFLICT:
                this.requestId = requireNonBlank(requestId, "requestId");
                this.tasks = new ArrayList<Task>();
                this.task = task;
                this.revision = -1L;
                break;
            case LOGIN_SUCCESS:
            case SUCCESS:
            case ERROR:
                this.requestId = requireNonBlank(requestId, "requestId");
                this.tasks = new ArrayList<Task>();
                this.task = null;
                this.revision = -1L;
                break;
            default:
                throw new IllegalArgumentException("不支援的訊息類型: " + type);
        }
    }

    /**
     * 建立登入成功回應。
     *
     * @param requestId 原始 LOGIN 命令的請求 ID
     * @param message 人類可閱讀的成功說明
     * @return LOGIN_SUCCESS 訊息
     */
    public static Message loginSuccess(String requestId, String message) {
        return new Message(
                Type.LOGIN_SUCCESS, requestId, message, Collections.emptyList(), null, -1L);
    }

    /**
     * 建立一般操作成功回應。
     *
     * @param requestId 原始命令的請求 ID
     * @param message 人類可閱讀的成功說明
     * @return SUCCESS 訊息
     */
    public static Message success(String requestId, String message) {
        return new Message(Type.SUCCESS, requestId, message, Collections.emptyList(), null, -1L);
    }

    /**
     * 建立一般操作失敗回應。
     *
     * @param requestId 原始命令的請求 ID
     * @param message 人類可閱讀的錯誤說明
     * @return ERROR 訊息
     */
    public static Message error(String requestId, String message) {
        return new Message(Type.ERROR, requestId, message, Collections.emptyList(), null, -1L);
    }

    /**
     * 建立對 GET_TASKS 的完整清單回應。
     *
     * @param requestId 原始 GET_TASKS 命令的請求 ID
     * @param tasks 完整任務清單；可為空清單但不可為 {@code null}
     * @param revision 此清單快照的非負修訂序號
     * @return TASK_LIST 訊息
     */
    public static Message taskList(String requestId, List<Task> tasks, long revision) {
        return new Message(
                Type.TASK_LIST,
                requestId,
                "取得任務清單成功。",
                tasks,
                null,
                revision);
    }

    /**
     * 建立任務異動後向所有已登入 Client 廣播的完整清單。
     *
     * @param tasks 最新完整任務清單；可為空清單但不可為 {@code null}
     * @param revision 此清單快照的非負修訂序號
     * @return 不綁定 requestId 的 TASK_UPDATED 訊息
     */
    public static Message taskUpdated(List<Task> tasks, long revision) {
        return new Message(
                Type.TASK_UPDATED,
                null,
                "任務清單已更新。",
                tasks,
                null,
                revision);
    }

    /**
     * 建立任務版本衝突回應。
     *
     * @param requestId 原始 UPDATE_TASK 或 DELETE_TASK 命令的請求 ID
     * @param message 人類可閱讀的衝突說明
     * @param latestTask Server 目前的最新任務；任務已刪除或無法取得時可為 {@code null}
     * @return VERSION_CONFLICT 訊息
     */
    public static Message versionConflict(
            String requestId,
            String message,
            Task latestTask) {
        return new Message(
                Type.VERSION_CONFLICT,
                requestId,
                message,
                Collections.emptyList(),
                latestTask,
                -1L);
    }

    /** @return 訊息類型 */
    public Type getType() {
        return type;
    }

    /** @return 對應的原始請求 ID；廣播訊息為 {@code null} */
    public String getRequestId() {
        return requestId;
    }

    /** @return 人類可閱讀的結果或錯誤說明 */
    public String getMessage() {
        return message;
    }

    /**
     * 取得不可修改的任務清單快照。
     *
     * @return TASK_LIST 或 TASK_UPDATED 的完整清單；其他訊息為空清單
     */
    public List<Task> getTasks() {
        return Collections.unmodifiableList(tasks);
    }

    /** @return 版本衝突時的最新任務；其他訊息或無最新資料時為 {@code null} */
    public Task getTask() {
        return task;
    }

    /** @return 清單修訂序號；非清單訊息為 -1 */
    public long getRevision() {
        return revision;
    }

    private static ArrayList<Task> immutableTaskSnapshot(List<Task> tasks) {
        if (tasks == null) {
            throw new IllegalArgumentException("tasks 不可為 null");
        }
        ArrayList<Task> snapshot = new ArrayList<Task>(tasks.size());
        for (Task item : tasks) {
            if (item == null) {
                throw new IllegalArgumentException("tasks 不可包含 null 元素");
            }
            snapshot.add(item);
        }
        return snapshot;
    }

    private static void requireNonNegativeRevision(long revision) {
        if (revision < 0L) {
            throw new IllegalArgumentException("清單訊息的 revision 不得小於 0");
        }
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldName + " 不可為 null 或空白");
        }
        return value.trim();
    }

    private static <T> T requireNonNull(T value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " 不可為 null");
        }
        return value;
    }
}
