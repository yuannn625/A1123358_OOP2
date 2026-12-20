package server;

/**
 * 【設計模式一：Command Pattern】【Command Interface】
 *
 * <p>每個具體命令封裝一次網路請求、操作者與 Receiver，並由 execute() 執行。</p>
 */
public interface CommandHandler {
    CommandExecutionResult execute();
}
