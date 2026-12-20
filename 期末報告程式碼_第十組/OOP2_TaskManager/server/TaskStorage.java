package server;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import shared.Task;

/** 負責正式任務資料的安全載入與保存。 */
public class TaskStorage {
    private static final int MAX_TASKS = 10_000;

    private final Path storagePath;

    public TaskStorage(String filePath) {
        if (filePath == null || filePath.trim().isEmpty()) {
            throw new IllegalArgumentException("filePath 不可為空白");
        }
        this.storagePath = Paths.get(filePath).toAbsolutePath().normalize();
    }

    /**
     * 載入並逐筆驗證正式任務。檔案不存在時回傳空清單；格式損壞時拋出例外，
     * 不會以空資料靜默覆寫原檔。
     */
    public synchronized List<Task> loadTasks() throws IOException, ClassNotFoundException {
        if (!Files.exists(storagePath)) {
            return new ArrayList<Task>();
        }

        Object loaded;
        try (ObjectInputStream input = new ObjectInputStream(
                new FileInputStream(storagePath.toFile()))) {
            input.setObjectInputFilter(TaskStorage::filterStoredObject);
            loaded = input.readObject();
        }

        if (!(loaded instanceof List<?>)) {
            throw new IOException("任務儲存檔格式不正確：根物件不是 List");
        }
        List<?> rawList = (List<?>) loaded;
        if (rawList.size() > MAX_TASKS) {
            throw new IOException("任務儲存檔超過允許的任務數量");
        }

        ArrayList<Task> validated = new ArrayList<Task>(rawList.size());
        Set<String> ids = new HashSet<String>();
        for (Object item : rawList) {
            if (!(item instanceof Task)) {
                throw new IOException("任務儲存檔包含非 Task 元素");
            }
            Task task = validateFormalTask((Task) item);
            if (!ids.add(task.getId())) {
                throw new IOException("任務儲存檔包含重複 ID：" + task.getId());
            }
            validated.add(task);
        }
        return validated;
    }

    /**
     * 將完整正式清單寫入同目錄暫存檔，再替換正式檔案。
     *
     * <p>檔案系統不支援 ATOMIC_MOVE 時，先保留既有檔案備份；替換失敗會嘗試
     * 還原，且 IOException 會傳回 TaskService 使記憶體狀態不提交。</p>
     */
    public synchronized void saveTasks(List<Task> tasks) throws IOException {
        if (tasks == null) {
            throw new IllegalArgumentException("tasks 不可為 null");
        }
        if (tasks.size() > MAX_TASKS) {
            throw new IOException("任務數量超過保存上限");
        }

        ArrayList<Task> snapshot = new ArrayList<Task>(tasks.size());
        Set<String> ids = new HashSet<String>();
        for (Task task : tasks) {
            Task validated = validateFormalTask(task);
            if (!ids.add(validated.getId())) {
                throw new IOException("無法保存重複 ID：" + validated.getId());
            }
            snapshot.add(validated);
        }

        Path parent = storagePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tempFile = Files.createTempFile(
                parent,
                storagePath.getFileName().toString() + ".",
                ".tmp");
        boolean moved = false;
        try {
            try (ObjectOutputStream output = new ObjectOutputStream(
                    new FileOutputStream(tempFile.toFile()))) {
                output.writeObject(snapshot);
                output.flush();
            }

            try {
                Files.move(
                        tempFile,
                        storagePath,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                moved = true;
            } catch (AtomicMoveNotSupportedException exception) {
                replaceWithBackupFallback(tempFile);
                moved = true;
            }
        } finally {
            if (!moved) {
                Files.deleteIfExists(tempFile);
            }
        }
    }

    private void replaceWithBackupFallback(Path tempFile) throws IOException {
        Path backupPath = storagePath.resolveSibling(
                storagePath.getFileName().toString() + ".bak");
        boolean hadOriginal = Files.exists(storagePath);
        if (hadOriginal) {
            Files.copy(
                    storagePath,
                    backupPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES);
        }
        try {
            Files.move(tempFile, storagePath, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(backupPath);
        } catch (IOException failure) {
            if (hadOriginal && Files.exists(backupPath)) {
                try {
                    Files.copy(
                            backupPath,
                            storagePath,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.COPY_ATTRIBUTES);
                } catch (IOException restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            }
            throw failure;
        }
    }

    private static Task validateFormalTask(Task task) throws IOException {
        if (task == null || task.getVersion() < 1) {
            throw new IOException("儲存資料只能包含 version >= 1 的正式任務");
        }
        try {
            return new Task(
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
            throw new IOException("儲存資料包含不合法 Task：" + exception.getMessage(), exception);
        }
    }

    private static ObjectInputFilter.Status filterStoredObject(
            ObjectInputFilter.FilterInfo info) {
        if (info.depth() > 24L
                || (info.arrayLength() >= 0L && info.arrayLength() > MAX_TASKS)) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> serialClass = info.serialClass();
        if (serialClass == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        if (serialClass.isArray()) {
            Class<?> component = serialClass;
            while (component.isArray()) {
                component = component.getComponentType();
            }
            return component.isPrimitive()
                    || component == Object.class
                    || component == String.class
                    || component.getName().startsWith("shared.")
                    ? ObjectInputFilter.Status.ALLOWED
                    : ObjectInputFilter.Status.REJECTED;
        }
        String name = serialClass.getName();
        if (name.startsWith("shared.")
                || name.equals("java.util.ArrayList")
                || name.equals("java.lang.String")
                || name.equals("java.lang.Enum")
                || name.equals("java.lang.Object")
                || name.equals("java.time.Ser")
                || name.equals("java.time.LocalDate")
                || name.equals("java.time.LocalDateTime")
                || name.equals("java.time.LocalTime")) {
            return ObjectInputFilter.Status.ALLOWED;
        }
        return ObjectInputFilter.Status.REJECTED;
    }
}
