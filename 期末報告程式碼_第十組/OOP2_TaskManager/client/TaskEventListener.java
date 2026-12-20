package client;

import java.util.List;

import shared.Message;
import shared.Task;

/**
 * 【設計模式二：Observer Pattern】【Observer Interface】
 *
 * 接收 {@code NetworkClient} 的連線、任務及操作結果事件。
 *
 * <p>未來 {@code NetworkClient} 必須使用 {@code SwingUtilities.invokeLater}，
 * 將本介面的所有回呼安排在 Swing Event Dispatch Thread（EDT）執行，
 * GUI 不需要自行處理網路接收執行緒。</p>
 */
public interface TaskEventListener {

    /**
     * 在收到 TASK_LIST 或 TASK_UPDATED，且通過 revision 新舊判斷後觸發。
     *
     * <p>傳入值是目前已接受的完整最新任務清單，可供 GUI 更新任務表格、
     * 篩選結果、各狀態數量及完成比例。NetworkClient 不得將可任意修改的
     * 內部清單直接交給監聽者。</p>
     *
     * @param tasks 完整且不可由監聽者修改的最新任務清單
     */
    void onTasksUpdated(List<Task> tasks);

    /**
     * 通知 GUI 目前是否可進行任務操作。
     *
     * <p>{@code true} 只代表登入成功、初始任務清單同步完成，且目前連線仍可用；
     * {@code false} 代表尚未完成連線、連線失敗、主動中斷或發生非預期斷線。</p>
     *
     * @param connected {@code true} 表示已連線且完成初始同步；否則為 {@code false}
     */
    void onConnectionChanged(boolean connected);

    /**
     * 傳遞 Server 對特定 Command 回傳的操作結果。
     *
     * <p>主要包含 LOGIN_SUCCESS、SUCCESS、ERROR 與 VERSION_CONFLICT；Message
     * 會保留原始 requestId，供 GUI 對應送出的操作。TASK_LIST 與 TASK_UPDATED
     * 的清單內容主要透過 {@link #onTasksUpdated(List)} 通知。</p>
     *
     * @param message Server 回傳的操作結果，不可為 {@code null}
     */
    void onCommandResult(Message message);

    /**
     * 通知 GUI 發生本機或網路層級錯誤。
     *
     * <p>適用於連線拒絕、Socket 異常、命令傳送失敗或非預期斷線；此事件
     * 不等同於 Server 主動回傳的 ERROR Message，後者應由
     * {@link #onCommandResult(Message)} 傳遞。</p>
     *
     * @param message 適合顯示或記錄的人類可閱讀錯誤說明
     */
    void onError(String message);
}
