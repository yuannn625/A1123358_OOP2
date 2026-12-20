package server;

import shared.Message;

/** Command Pattern 執行結果：回應 Message 與可選的一致廣播快照。 */
public final class CommandExecutionResult {
    private final Message response;
    private final TaskService.TaskSnapshot broadcastSnapshot;

    private CommandExecutionResult(
            Message response,
            TaskService.TaskSnapshot broadcastSnapshot) {
        if (response == null) {
            throw new IllegalArgumentException("response 不可為 null");
        }
        this.response = response;
        this.broadcastSnapshot = broadcastSnapshot;
    }

    public static CommandExecutionResult responseOnly(Message response) {
        return new CommandExecutionResult(response, null);
    }

    public static CommandExecutionResult withBroadcast(
            Message response,
            TaskService.TaskSnapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot 不可為 null");
        }
        return new CommandExecutionResult(response, snapshot);
    }

    public Message getResponse() {
        return response;
    }

    public TaskService.TaskSnapshot getBroadcastSnapshot() {
        return broadcastSnapshot;
    }

    public boolean shouldBroadcast() {
        return broadcastSnapshot != null;
    }
}
