package shared;

import java.io.Serializable;
import java.util.UUID;

/**
 * 定義 Client 傳送給 Server 的標準操作請求。
 *
 * <p>請使用本類別提供的靜態工廠方法建立命令，避免產生欄位不一致的請求。</p>
 */
public final class Command implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Client 可送出的命令類型。 */
    public enum Type {
        LOGIN,
        LOGOUT,
        GET_TASKS,
        ADD_TASK,
        UPDATE_TASK,
        DELETE_TASK
    }

    private final Type type;
    private final String requestId;
    private final String username;
    private final Task task;
    private final String taskId;
    private final int expectedVersion;

    private Command(
            Type type,
            String requestId,
            String username,
            Task task,
            String taskId,
            int expectedVersion) {
        this.type = requireNonNull(type, "type");
        this.requestId = requireNonBlank(requestId, "requestId");

        switch (type) {
            case LOGIN:
                this.username = requireNonBlank(username, "username");
                this.task = null;
                this.taskId = null;
                this.expectedVersion = 0;
                break;
            case ADD_TASK:
                if (task == null || task.getVersion() != 0) {
                    throw new IllegalArgumentException("ADD_TASK 必須提供 version 為 0 的任務草稿");
                }
                this.username = null;
                this.task = task;
                this.taskId = null;
                this.expectedVersion = 0;
                break;
            case UPDATE_TASK:
                if (task == null || isBlank(task.getId()) || task.getVersion() < 1) {
                    throw new IllegalArgumentException(
                            "UPDATE_TASK 必須提供具有有效 ID 且 version 大於等於 1 的正式任務");
                }
                this.username = null;
                this.task = task;
                this.taskId = null;
                this.expectedVersion = task.getVersion();
                break;
            case DELETE_TASK:
                this.username = null;
                this.task = null;
                this.taskId = requireNonBlank(taskId, "taskId");
                if (expectedVersion < 1) {
                    throw new IllegalArgumentException(
                            "DELETE_TASK 的 expectedVersion 必須大於等於 1");
                }
                this.expectedVersion = expectedVersion;
                break;
            case LOGOUT:
            case GET_TASKS:
                this.username = null;
                this.task = null;
                this.taskId = null;
                this.expectedVersion = 0;
                break;
            default:
                throw new IllegalArgumentException("不支援的命令類型: " + type);
        }
    }

    /**
     * 建立登入命令。
     *
     * @param username 使用者身分名稱，不可為空白
     * @return LOGIN 命令
     */
    public static Command login(String username) {
        return new Command(Type.LOGIN, newRequestId(), username, null, null, 0);
    }

    /** @return LOGOUT 命令 */
    public static Command logout() {
        return new Command(Type.LOGOUT, newRequestId(), null, null, null, 0);
    }

    /** @return GET_TASKS 命令 */
    public static Command getTasks() {
        return new Command(Type.GET_TASKS, newRequestId(), null, null, null, 0);
    }

    /**
     * 建立新增任務命令。
     *
     * @param task version 為 0 的任務草稿
     * @return ADD_TASK 命令
     */
    public static Command addTask(Task task) {
        return new Command(Type.ADD_TASK, newRequestId(), null, task, null, 0);
    }

    /**
     * 建立修改任務命令；expectedVersion 會自動取自 task.getVersion()。
     *
     * @param task 具有 ID 及正式版本的任務內容
     * @return UPDATE_TASK 命令
     */
    public static Command updateTask(Task task) {
        return new Command(Type.UPDATE_TASK, newRequestId(), null, task, null, 0);
    }

    /**
     * 建立刪除任務命令。
     *
     * @param taskId 要刪除的任務 ID
     * @param expectedVersion Client 所持有的原始任務版本
     * @return DELETE_TASK 命令
     */
    public static Command deleteTask(String taskId, int expectedVersion) {
        return new Command(
                Type.DELETE_TASK,
                newRequestId(),
                null,
                null,
                taskId,
                expectedVersion);
    }

    /** @return 命令類型 */
    public Type getType() {
        return type;
    }

    /** @return 本次請求的唯一識別碼 */
    public String getRequestId() {
        return requestId;
    }

    /** @return LOGIN 使用的身分名稱；其他命令為 {@code null} */
    public String getUsername() {
        return username;
    }

    /** @return ADD_TASK 或 UPDATE_TASK 的任務；其他命令為 {@code null} */
    public Task getTask() {
        return task;
    }

    /** @return DELETE_TASK 的任務 ID；其他命令為 {@code null} */
    public String getTaskId() {
        return taskId;
    }

    /** @return 修改或刪除使用的原始版本；不使用版本的命令為 0 */
    public int getExpectedVersion() {
        return expectedVersion;
    }

    private static String newRequestId() {
        return UUID.randomUUID().toString();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (isBlank(value)) {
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
