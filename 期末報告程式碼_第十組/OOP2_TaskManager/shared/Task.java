package shared;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 定義 Server、Client 與 GUI 共用的一筆任務資料。
 *
 * <p>本類別採不可變設計；若要編輯使用者可修改的內容，請使用
 * {@link #withEditedContent(String, String, String, LocalDate, Status)} 建立新物件。</p>
 */
public final class Task implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 任務狀態及 GUI 可使用的中文顯示名稱。 */
    public enum Status {
        TODO("未開始"),
        IN_PROGRESS("進行中"),
        DONE("已完成");

        private final String displayName;

        Status(String displayName) {
            this.displayName = displayName;
        }

        /**
         * 取得適合顯示於使用者介面的中文名稱。
         *
         * @return 狀態的中文顯示名稱
         */
        public String getDisplayName() {
            return displayName;
        }
    }

    private final String id;
    private final String title;
    private final String description;
    private final String assignee;
    private final LocalDate dueDate;
    private final Status status;
    private final int version;
    private final String createdBy;
    private final LocalDateTime createdAt;
    private final String updatedBy;
    private final LocalDateTime updatedAt;

    /**
     * 建立一筆完整任務資料。
     *
     * <p>version 為 0 時代表尚未由 Server 正式建立的草稿，Server 管理欄位可為
     * {@code null}；version 大於等於 1 時，ID、建立資訊及最後修改資訊皆為必填。</p>
     *
     * @param id 唯一任務 ID；草稿可為 {@code null}
     * @param title 任務名稱，不可為空白
     * @param description 任務詳細說明；{@code null} 會轉為空字串
     * @param assignee 任務負責人，不可為空白
     * @param dueDate 截止日期，不可為 {@code null}
     * @param status 任務狀態，不可為 {@code null}
     * @param version 任務版本，不可小於 0
     * @param createdBy 建立者；正式任務不可為空白
     * @param createdAt 建立時間；正式任務不可為 {@code null}
     * @param updatedBy 最後修改者；正式任務不可為空白
     * @param updatedAt 最後修改時間；正式任務不可為 {@code null}
     * @throws IllegalArgumentException 欄位不符合結構性規則時
     */
    public Task(
            String id,
            String title,
            String description,
            String assignee,
            LocalDate dueDate,
            Status status,
            int version,
            String createdBy,
            LocalDateTime createdAt,
            String updatedBy,
            LocalDateTime updatedAt) {
        if (version < 0) {
            throw new IllegalArgumentException("version 不得小於 0");
        }

        this.title = requireNonBlank(title, "title");
        this.description = description == null ? "" : description;
        this.assignee = requireNonBlank(assignee, "assignee");
        this.dueDate = requireNonNull(dueDate, "dueDate");
        this.status = requireNonNull(status, "status");
        this.version = version;

        if (version >= 1) {
            this.id = requireNonBlank(id, "id");
            this.createdBy = requireNonBlank(createdBy, "createdBy");
            this.createdAt = requireNonNull(createdAt, "createdAt");
            this.updatedBy = requireNonBlank(updatedBy, "updatedBy");
            this.updatedAt = requireNonNull(updatedAt, "updatedAt");
        } else {
            this.id = trimToNull(id);
            this.createdBy = trimToNull(createdBy);
            this.createdAt = createdAt;
            this.updatedBy = trimToNull(updatedBy);
            this.updatedAt = updatedAt;
        }
    }

    /**
     * 建立尚未送交 Server 的新增任務草稿。
     *
     * @param title 任務名稱
     * @param description 任務詳細說明；可為 {@code null}
     * @param assignee 任務負責人
     * @param dueDate 截止日期
     * @return version 為 0、狀態為 TODO 的任務草稿
     */
    public static Task newDraft(
            String title,
            String description,
            String assignee,
            LocalDate dueDate) {
        return new Task(
                null,
                title,
                description,
                assignee,
                dueDate,
                Status.TODO,
                0,
                null,
                null,
                null,
                null);
    }

    /**
     * 建立具有新可編輯內容的任務副本。
     *
     * <p>ID、version、建立資訊及最後修改資訊均保持不變；Server 驗證成功後，
     * 才能建立遞增版本及更新修改資訊的正式任務。</p>
     *
     * @param title 新任務名稱
     * @param description 新詳細說明
     * @param assignee 新負責人
     * @param dueDate 新截止日期
     * @param status 新狀態
     * @return 修改內容後的新 Task，不會改變原物件
     */
    public Task withEditedContent(
            String title,
            String description,
            String assignee,
            LocalDate dueDate,
            Status status) {
        return new Task(
                id,
                title,
                description,
                assignee,
                dueDate,
                status,
                version,
                createdBy,
                createdAt,
                updatedBy,
                updatedAt);
    }

    /** @return 唯一任務 ID；草稿可能為 {@code null} */
    public String getId() {
        return id;
    }

    /** @return 任務名稱 */
    public String getTitle() {
        return title;
    }

    /** @return 任務詳細說明，不會為 {@code null} */
    public String getDescription() {
        return description;
    }

    /** @return 任務負責人 */
    public String getAssignee() {
        return assignee;
    }

    /** @return 截止日期 */
    public LocalDate getDueDate() {
        return dueDate;
    }

    /** @return 任務狀態 */
    public Status getStatus() {
        return status;
    }

    /** @return 任務版本；草稿為 0，正式任務從 1 開始 */
    public int getVersion() {
        return version;
    }

    /** @return 建立者；草稿可能為 {@code null} */
    public String getCreatedBy() {
        return createdBy;
    }

    /** @return 建立時間；草稿可能為 {@code null} */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** @return 最後修改者；草稿可能為 {@code null} */
    public String getUpdatedBy() {
        return updatedBy;
    }

    /** @return 最後修改時間；草稿可能為 {@code null} */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /**
     * 回傳方便開發期間檢查欄位的文字內容。
     *
     * @return 包含所有任務欄位的字串
     */
    @Override
    public String toString() {
        return "Task{" +
                "id='" + id + '\'' +
                ", title='" + title + '\'' +
                ", description='" + description + '\'' +
                ", assignee='" + assignee + '\'' +
                ", dueDate=" + dueDate +
                ", status=" + status +
                ", version=" + version +
                ", createdBy='" + createdBy + '\'' +
                ", createdAt=" + createdAt +
                ", updatedBy='" + updatedBy + '\'' +
                ", updatedAt=" + updatedAt +
                '}';
    }

    private static String requireNonBlank(String value, String fieldName) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new IllegalArgumentException(fieldName + " 不可為 null 或空白");
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static <T> T requireNonNull(T value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " 不可為 null");
        }
        return value;
    }
}
