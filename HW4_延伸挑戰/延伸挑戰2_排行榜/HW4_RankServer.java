import java.io.*;
import java.net.*;
import java.util.*;

public class HW4_RankServer {

    // 玩家名稱 -> 勝場
    private static final HashMap<String, Integer> wins = new HashMap<>();

    // 在線玩家
    private static final HashSet<String> onlinePlayers = new HashSet<>();

    // 所有在線 Client 的輸出串流
    private static final ArrayList<PrintWriter> clients = new ArrayList<>();

    public static void main(String[] args) {

        try {
            ServerSocket server = new ServerSocket(2525);

            System.out.println("排行榜骰子伺服器啟動...");
            System.out.println("等待玩家連線...");

            while (true) {

                Socket socket = server.accept();

                System.out.println(
                        "收到連線：" + socket.getInetAddress()
                );

                // 一位玩家一條執行緒
                new Thread(() -> serve(socket)).start();
            }

        } catch (IOException e) {

            System.out.println(
                    "Server 錯誤：" + e.getMessage()
            );
        }
    }

    private static void serve(Socket socket) {

        String playerName = null;
        boolean joined = false;
        PrintWriter out = null;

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

            // =========================
            // 登入
            // =========================
            String firstCommand = in.readLine();

            if (firstCommand == null ||
                    !firstCommand.startsWith("JOIN\t")) {

                send(out,
                        "JOIN_FAIL\t登入格式錯誤");

                return;
            }

            playerName =
                    firstCommand.substring(5).trim();

            if (playerName.isEmpty()) {

                send(out,
                        "JOIN_FAIL\t玩家名稱不可空白");

                return;
            }

            // 防止同名玩家同時登入
            synchronized (onlinePlayers) {

                if (onlinePlayers.contains(playerName)) {

                    send(out,
                            "JOIN_FAIL\t這個玩家名稱已經有人使用");

                    return;
                }

                onlinePlayers.add(playerName);
                joined = true;
            }

            // 新玩家從 0 勝開始
            synchronized (wins) {

                wins.putIfAbsent(
                        playerName,
                        0
                );
            }

            // 加入 Client 廣播清單
            synchronized (clients) {

                clients.add(out);
            }

            send(out,
                    "JOIN_OK\t" + playerName);

            System.out.println(
                    playerName + " 已加入遊戲"
            );

            // 有新玩家加入後同步排行榜
            broadcastRanking();

            Random rnd = new Random();

            String cmd;

            // =========================
            // 接收指令
            // =========================
            while ((cmd = in.readLine()) != null) {

                System.out.println(
                        playerName + " -> " + cmd
                );

                // =====================
                // 擲骰子
                // =====================
                if (cmd.equals("ROLL")) {

                    int p1 = roll(rnd);
                    int p2 = roll(rnd);

                    int d1 = roll(rnd);
                    int d2 = roll(rnd);

                    int playerTotal =
                            p1 + p2;

                    int dealerTotal =
                            d1 + d2;

                    String result;

                    if (playerTotal > dealerTotal) {

                        result = "WIN";

                        // 玩家勝場 +1
                        synchronized (wins) {

                            int oldWin =
                                    wins.getOrDefault(
                                            playerName,
                                            0
                                    );

                            wins.put(
                                    playerName,
                                    oldWin + 1
                            );
                        }

                    } else if (playerTotal < dealerTotal) {

                        result = "LOSE";

                    } else {

                        result = "TIE";
                    }

                    /*
                     * 遊戲結果格式：
                     * GAME 玩家1 玩家2 莊家1 莊家2 結果
                     */
                    send(
                            out,
                            "GAME\t"
                            + p1 + "\t"
                            + p2 + "\t"
                            + d1 + "\t"
                            + d2 + "\t"
                            + result
                    );

                    /*
                     * 重要修改：
                     * 每次有人擲完骰子，
                     * Server 主動把最新排行榜
                     * 廣播給所有 Client
                     */
                    broadcastRanking();

                // =====================
                // 手動查排行榜
                // =====================
                } else if (cmd.equals("RANK")) {

                    send(
                            out,
                            createRankingMessage()
                    );

                // =====================
                // 離開
                // =====================
                } else if (cmd.equals("BYE")) {

                    break;
                }
            }

        } catch (IOException e) {

            System.out.println(
                    "玩家連線中斷：" +
                    e.getMessage()
            );

        } finally {

            // 從 Client 清單移除
            if (out != null) {

                synchronized (clients) {

                    clients.remove(out);
                }
            }

            // 移除在線狀態
            if (joined && playerName != null) {

                synchronized (onlinePlayers) {

                    onlinePlayers.remove(
                            playerName
                    );
                }

                System.out.println(
                        playerName + " 已離開"
                );
            }

            try {

                socket.close();

            } catch (IOException e) {

                // 不另外處理
            }
        }
    }

    // =============================
    // 產生排行榜訊息
    // =============================
    private static String createRankingMessage() {

        ArrayList<Map.Entry<String, Integer>> list;

        synchronized (wins) {

            list = new ArrayList<>(
                    wins.entrySet()
            );
        }

        // 勝場由高到低
        list.sort(
                (a, b) -> {

                    int result =
                            b.getValue()
                             .compareTo(
                                     a.getValue()
                             );

                    // 同勝場時用名稱排序
                    if (result == 0) {

                        return a.getKey()
                                .compareTo(
                                        b.getKey()
                                );
                    }

                    return result;
                }
        );

        StringBuilder result =
                new StringBuilder(
                        "RANK_UPDATE"
                );

        int count =
                Math.min(
                        3,
                        list.size()
                );

        for (int i = 0; i < count; i++) {

            Map.Entry<String, Integer> entry =
                    list.get(i);

            result.append("\t")
                    .append(i + 1)
                    .append(". ")
                    .append(entry.getKey())
                    .append("  ")
                    .append(entry.getValue())
                    .append("勝");
        }

        return result.toString();
    }

    // =============================
    // 廣播排行榜
    // =============================
    private static void broadcastRanking() {

        String ranking =
                createRankingMessage();

        synchronized (clients) {

            for (PrintWriter client : clients) {

                send(
                        client,
                        ranking
                );
            }
        }
    }

    // 避免多個執行緒同時寫同一個 Client
    private static void send(
            PrintWriter out,
            String message) {

        synchronized (out) {

            out.println(message);
        }
    }

    // 1～6
    private static int roll(Random rnd) {

        return rnd.nextInt(6) + 1;
    }
}