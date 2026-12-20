package server;

import shared.Task;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 負責將任務清單序列化至本地檔案，以及伺服器啟動時載入既有資料。
 */
public class TaskStorage {
    private final Path storagePath;

    public TaskStorage(String filePath) {
        this.storagePath = Paths.get(filePath);
    }

    /**
     * 從檔案載入既有任務清單。若檔案不存在則回傳空清單。
     */
    @SuppressWarnings("unchecked")
    public synchronized List<Task> loadTasks() throws IOException, ClassNotFoundException {
        if (!Files.exists(storagePath)) {
            return new ArrayList<>();
        }
        try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(storagePath.toFile()))) {
            Object obj = ois.readObject();
            if (obj instanceof List<?>) {
                return new ArrayList<>((List<Task>) obj);
            }
            throw new IOException("任務儲存檔格式不正確");
        }
    }

    /**
     * 以原子寫入方式保存任務清單。若寫入失敗將拋出 IOException，確保不破壞既有檔案。
     */
    public synchronized void saveTasks(List<Task> tasks) throws IOException {
        Path parent = storagePath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }

        Path tempFile = storagePath.resolveSibling(storagePath.getFileName() + ".tmp");
        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(tempFile.toFile()))) {
            oos.writeObject(new ArrayList<>(tasks));
            oos.flush();
        }

        Files.move(
                tempFile,
                storagePath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
        );
    }
}
