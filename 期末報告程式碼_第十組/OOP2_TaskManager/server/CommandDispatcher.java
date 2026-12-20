package server;

import java.util.EnumMap;
import java.util.Map;

import shared.Command;

/**
 * 【設計模式一：Command Pattern】【Invoker】
 *
 * <p>將 shared.Command 資料物件轉換成真正具有 execute() 責任的 Concrete
 * Command。TaskServer 不再以 switch 直接呼叫 TaskService CRUD。</p>
 */
public final class CommandDispatcher {
    private final TaskService receiver;
    private final Map<Command.Type, CommandFactory> factories =
            new EnumMap<Command.Type, CommandFactory>(Command.Type.class);

    public CommandDispatcher(TaskService receiver) {
        if (receiver == null) {
            throw new IllegalArgumentException("receiver 不可為 null");
        }
        this.receiver = receiver;
        factories.put(Command.Type.GET_TASKS, GetTasksCommand::new);
        factories.put(Command.Type.ADD_TASK, AddTaskCommand::new);
        factories.put(Command.Type.UPDATE_TASK, UpdateTaskCommand::new);
        factories.put(Command.Type.DELETE_TASK, DeleteTaskCommand::new);
    }

    /** 建立具體命令並實際呼叫 execute()。 */
    public CommandExecutionResult dispatch(Command request, String operatorUsername) {
        if (request == null || request.getType() == null) {
            throw new IllegalArgumentException("request 或 type 不可為 null");
        }
        CommandFactory factory = factories.get(request.getType());
        if (factory == null) {
            throw new IllegalArgumentException("此命令不由 Task Command Dispatcher 處理");
        }
        CommandHandler command = factory.create(receiver, request, operatorUsername);
        return command.execute();
    }

    private interface CommandFactory {
        CommandHandler create(TaskService receiver, Command request, String operatorUsername);
    }

    /** 【Concrete Command】查詢完整清單。 */
    private static final class GetTasksCommand implements CommandHandler {
        private final TaskService receiver;
        private final Command request;

        private GetTasksCommand(
                TaskService receiver,
                Command request,
                String operatorUsername) {
            this.receiver = receiver;
            this.request = request;
        }

        @Override
        public CommandExecutionResult execute() {
            return receiver.executeGetTasks(request);
        }
    }

    /** 【Concrete Command】新增任務。 */
    private static final class AddTaskCommand implements CommandHandler {
        private final TaskService receiver;
        private final Command request;
        private final String operatorUsername;

        private AddTaskCommand(
                TaskService receiver,
                Command request,
                String operatorUsername) {
            this.receiver = receiver;
            this.request = request;
            this.operatorUsername = operatorUsername;
        }

        @Override
        public CommandExecutionResult execute() {
            return receiver.executeAddTask(request, operatorUsername);
        }
    }

    /** 【Concrete Command】修改任務。 */
    private static final class UpdateTaskCommand implements CommandHandler {
        private final TaskService receiver;
        private final Command request;
        private final String operatorUsername;

        private UpdateTaskCommand(
                TaskService receiver,
                Command request,
                String operatorUsername) {
            this.receiver = receiver;
            this.request = request;
            this.operatorUsername = operatorUsername;
        }

        @Override
        public CommandExecutionResult execute() {
            return receiver.executeUpdateTask(request, operatorUsername);
        }
    }

    /** 【Concrete Command】刪除任務。 */
    private static final class DeleteTaskCommand implements CommandHandler {
        private final TaskService receiver;
        private final Command request;
        private final String operatorUsername;

        private DeleteTaskCommand(
                TaskService receiver,
                Command request,
                String operatorUsername) {
            this.receiver = receiver;
            this.request = request;
            this.operatorUsername = operatorUsername;
        }

        @Override
        public CommandExecutionResult execute() {
            return receiver.executeDeleteTask(request, operatorUsername);
        }
    }
}
