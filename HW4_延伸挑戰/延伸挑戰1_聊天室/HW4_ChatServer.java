import java.io.*;
import java.net.*;
import java.util.*;

public class HW4_ChatServer {

    private static final ArrayList<PrintWriter> clients = new ArrayList<>();

    // 每個 Client 都會取得不同編號
    private static int nextClientId = 1;

    private static synchronized int getNextClientId() {
        return nextClientId++;
    }

    public static void main(String[] args) {

        try {
            ServerSocket server = new ServerSocket(2525);

            System.out.println("聊天室伺服器啟動...");
            System.out.println("等待使用者連線...");

            while (true) {

                Socket socket = server.accept();

                System.out.println(
                        "使用者連線：" + socket.getInetAddress()
                );

                // 一位使用者一條執行緒
                new Thread(() -> serve(socket)).start();
            }

        } catch (IOException e) {

            System.out.println(
                    "伺服器錯誤：" + e.getMessage()
            );
        }
    }

    private static void serve(Socket socket) {

        PrintWriter out = null;

        // Server 給這個 Client 一個唯一編號
        int clientId = getNextClientId();

        String userName = "匿名";

        try {

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(
                            socket.getInputStream(),
                            "UTF-8"
                    )
            );

            out = new PrintWriter(
                    new OutputStreamWriter(
                            socket.getOutputStream(),
                            "UTF-8"
                    ),
                    true
            );

            synchronized (clients) {
                clients.add(out);
            }

            // 告訴 Client 自己的編號
            out.println("ID\t" + clientId);

            String cmd;

            while ((cmd = in.readLine()) != null) {

                System.out.println(
                        "Client " + clientId + "：" + cmd
                );

                // Client 登入，取得名稱
                if (cmd.startsWith("JOIN\t")) {

                    userName = cmd.substring(5).trim();

                    if (userName.isEmpty()) {
                        userName = "匿名";
                    }

                    broadcast(
                            "SYS\t" +
                            userName +
                            " 進入聊天室"
                    );

                // Client 傳聊天訊息
                } else if (cmd.startsWith("SAY\t")) {

                    String message =
                            cmd.substring(4);

                    /*
                     * Server 廣播：
                     * MSG    clientId    名字    訊息
                     */
                    broadcast(
                            "MSG\t" +
                            clientId + "\t" +
                            userName + "\t" +
                            message
                    );

                } else if (cmd.equals("BYE")) {

                    break;
                }
            }

        } catch (IOException e) {

            System.out.println(
                    "Client " +
                    clientId +
                    " 連線中斷：" +
                    e.getMessage()
            );

        } finally {

            if (out != null) {

                synchronized (clients) {
                    clients.remove(out);
                }
            }

            try {
                socket.close();

            } catch (IOException e) {

                System.out.println(
                        "Socket 關閉失敗"
                );
            }

            broadcast(
                    "SYS\t" +
                    userName +
                    " 離開聊天室"
            );

            System.out.println(
                    "Client " +
                    clientId +
                    " 離開"
            );
        }
    }

    // 廣播訊息給所有 Client
    private static void broadcast(String message) {

        synchronized (clients) {

            for (PrintWriter client : clients) {

                client.println(message);
            }
        }
    }
}