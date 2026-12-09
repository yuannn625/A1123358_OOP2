import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import javax.swing.*;

public class HW4_RankClient extends JFrame {

    private RankDicePanel[] dice =
            new RankDicePanel[4];

    private JLabel lblPlayer =
            new JLabel("玩家", JLabel.CENTER);

    private JLabel lblDealer =
            new JLabel("莊家", JLabel.CENTER);

    private JLabel lblResult =
            new JLabel(
                    "按「擲骰子」開始",
                    JLabel.CENTER
            );

    private JLabel lblScore =
            new JLabel(
                    "本次遊戲：勝0 敗0 和0",
                    JLabel.CENTER
            );

    private JButton btnRoll =
            new JButton("擲骰子");

    private JButton btnRank =
            new JButton("查看排行榜");

    private JTextArea txtRank =
            new JTextArea();

    private BufferedReader in;
    private PrintWriter out;

    private Socket socket;

    private String playerName;

    private int win = 0;
    private int lose = 0;
    private int tie = 0;

    // 是否正在播放骰子動畫
    private boolean rolling = false;

    // 如果動畫期間收到排行榜，
    // 先暫存，動畫結束後再更新
    private String pendingRanking = null;

    public HW4_RankClient(String host)
            throws IOException {

        super("HW4 骰子排行榜");

        // =========================
        // 玩家名稱
        // =========================
        playerName =
                JOptionPane.showInputDialog(
                        null,
                        "請輸入玩家名稱："
                );

        if (playerName == null ||
                playerName.trim().isEmpty()) {

            playerName = "匿名";
        }

        playerName =
                playerName.trim();

        // =========================
        // 連接 Server
        // =========================
        socket =
                new Socket(
                        host,
                        2525
                );

        in = new BufferedReader(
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

        // 登入
        out.println(
                "JOIN\t" + playerName
        );

        String joinResult =
                in.readLine();

        if (joinResult == null ||
                !joinResult.startsWith(
                        "JOIN_OK"
                )) {

            String message =
                    "登入失敗";

            if (joinResult != null &&
                    joinResult.startsWith(
                            "JOIN_FAIL\t"
                    )) {

                message =
                        joinResult.substring(10);
            }

            socket.close();

            throw new IOException(
                    message
            );
        }

        setTitle(
                "HW4 骰子排行榜 - "
                + playerName
        );

        // =========================
        // 骰子畫面
        // =========================
        JPanel board =
                new JPanel(
                        new GridLayout(
                                2,
                                3,
                                12,
                                12
                        )
                );

        board.setBorder(
                BorderFactory.createEmptyBorder(
                        15,
                        15,
                        15,
                        15
                )
        );

        Color blue =
                new Color(
                        30,
                        110,
                        200
                );

        Color red =
                new Color(
                        210,
                        60,
                        50
                );

        board.add(lblPlayer);

        board.add(
                dice[0] =
                        new RankDicePanel(blue)
        );

        board.add(
                dice[1] =
                        new RankDicePanel(blue)
        );

        board.add(lblDealer);

        board.add(
                dice[2] =
                        new RankDicePanel(red)
        );

        board.add(
                dice[3] =
                        new RankDicePanel(red)
        );

        // =========================
        // 下方區域
        // =========================
        lblResult.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.BOLD,
                        20
                )
        );

        JPanel gameBottom =
                new JPanel(
                        new GridLayout(
                                4,
                                1,
                                5,
                                5
                        )
                );

        gameBottom.setBorder(
                BorderFactory.createEmptyBorder(
                        0,
                        15,
                        15,
                        15
                )
        );

        gameBottom.add(lblResult);
        gameBottom.add(lblScore);
        gameBottom.add(btnRoll);
        gameBottom.add(btnRank);

        JPanel gamePanel =
                new JPanel(
                        new BorderLayout()
                );

        gamePanel.add(
                board,
                BorderLayout.CENTER
        );

        gamePanel.add(
                gameBottom,
                BorderLayout.SOUTH
        );

        // =========================
        // 排行榜
        // =========================
        txtRank.setEditable(false);

        txtRank.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.PLAIN,
                        18
                )
        );

        txtRank.setText(
                "排行榜載入中..."
        );

        JLabel rankTitle =
                new JLabel(
                        "勝場排行榜 TOP 3",
                        JLabel.CENTER
                );

        rankTitle.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.BOLD,
                        20
                )
        );

        JPanel rankPanel =
                new JPanel(
                        new BorderLayout()
                );

        rankPanel.add(
                rankTitle,
                BorderLayout.NORTH
        );

        rankPanel.add(
                new JScrollPane(txtRank),
                BorderLayout.CENTER
        );

        rankPanel.setPreferredSize(
                new Dimension(
                        230,
                        0
                )
        );

        // =========================
        // 主畫面
        // =========================
        setLayout(
                new BorderLayout()
        );

        add(
                gamePanel,
                BorderLayout.CENTER
        );

        add(
                rankPanel,
                BorderLayout.EAST
        );

        // =========================
        // 按鈕
        // =========================
        btnRoll.addActionListener(
                e -> roll()
        );

        btnRank.addActionListener(
                e -> requestRank()
        );

        /*
         * 重要修改：
         * 背景執行緒一直等 Server 訊息
         *
         * 這樣 Server 主動送排行榜時
         * Client 也能立即收到
         */
        Thread receiver =
                new Thread(() -> {

                    try {

                        String data;

                        while ((data =
                                in.readLine())
                                != null) {

                            String received =
                                    data;

                            SwingUtilities
                                    .invokeLater(
                                        () ->
                                        processServerMessage(
                                                received
                                        )
                                    );
                        }

                    } catch (IOException e) {

                        SwingUtilities
                                .invokeLater(
                                    () ->
                                    lblResult.setText(
                                            "與伺服器的連線中斷"
                                    )
                                );
                    }
                });

        receiver.start();

        // =========================
        // 關閉視窗
        // =========================
        addWindowListener(
                new WindowAdapter() {

                    @Override
                    public void windowClosing(
                            WindowEvent e) {

                        out.println("BYE");

                        try {

                            socket.close();

                        } catch (
                                IOException ex) {

                            // 不另外處理
                        }
                    }
                }
        );

        setDefaultCloseOperation(
                JFrame.EXIT_ON_CLOSE
        );

        setSize(
                720,
                430
        );

        setLocationRelativeTo(null);
    }

    // =============================
    // 處理 Server 傳來的所有訊息
    // =============================
    private void processServerMessage(
            String data) {

        // 遊戲結果
        if (data.startsWith(
                "GAME\t")) {

            String[] result =
                    data.split("\t");

            if (result.length == 6) {

                String[] diceResult = {

                    result[1],
                    result[2],
                    result[3],
                    result[4],
                    result[5]
                };

                animate(
                        diceResult
                );
            }

        // 排行榜更新
        } else if (data.startsWith(
                "RANK_UPDATE")) {

            /*
             * 如果自己正在播放骰子動畫，
             * 等動畫結束再更新排行榜。
             *
             * 其他 Client 沒有動畫，
             * 所以會直接更新。
             */
            if (rolling) {

                pendingRanking =
                        data;

            } else {

                showRanking(data);
            }
        }
    }

    // =============================
    // 擲骰
    // =============================
    private void roll() {

        if (rolling) {
            return;
        }

        rolling = true;

        btnRoll.setEnabled(false);

        lblResult.setText(
                "擲骰中..."
        );

        // 不在這裡 readLine()
        // 由背景 receiver 統一接收
        out.println("ROLL");
    }

    // =============================
    // 動畫
    // =============================
    private void animate(
            String[] result) {

        int[] count = {0};

        Timer timer =
                new Timer(
                        60,
                        e -> {

                            for (
                                RankDicePanel d
                                : dice) {

                                d.setValue(
                                    (int)
                                    (Math.random()
                                    * 6)
                                    + 1
                                );
                            }

                            count[0]++;

                            if (count[0] == 12) {

                                ((Timer)
                                    e.getSource())
                                    .stop();

                                showResult(
                                        result
                                );

                                rolling = false;

                                btnRoll.setEnabled(
                                        true
                                );

                                /*
                                 * 如果動畫期間收到
                                 * 最新排行榜，
                                 * 現在才顯示
                                 */
                                if (pendingRanking
                                        != null) {

                                    showRanking(
                                            pendingRanking
                                    );

                                    pendingRanking =
                                            null;
                                }
                            }
                        }
                );

        timer.start();
    }

    // =============================
    // 顯示遊戲結果
    // =============================
    private void showResult(
            String[] result) {

        for (int i = 0;
             i < 4;
             i++) {

            dice[i].setValue(
                    Integer.parseInt(
                            result[i]
                    )
            );
        }

        int playerTotal =
                dice[0].getValue()
                + dice[1].getValue();

        int dealerTotal =
                dice[2].getValue()
                + dice[3].getValue();

        String message;

        if (result[4].equals(
                "WIN")) {

            win++;

            message =
                    "你贏了！";

        } else if (
                result[4].equals(
                        "LOSE")) {

            lose++;

            message =
                    "莊家贏！";

        } else {

            tie++;

            message =
                    "平手！";
        }

        lblResult.setText(
                message
                + "  "
                + playerTotal
                + " : "
                + dealerTotal
        );

        lblScore.setText(
                "本次遊戲：勝"
                + win
                + " 敗"
                + lose
                + " 和"
                + tie
        );
    }

    // =============================
    // 手動查排行榜
    // =============================
    private void requestRank() {

        out.println("RANK");
    }

    // =============================
    // 顯示排行榜
    // =============================
    private void showRanking(
            String response) {

        if (response == null ||
                !response.startsWith(
                        "RANK_UPDATE")) {

            return;
        }

        String[] data =
                response.split("\t");

        StringBuilder text =
                new StringBuilder();

        if (data.length == 1) {

            text.append(
                    "目前沒有排名資料"
            );

        } else {

            for (int i = 1;
                 i < data.length;
                 i++) {

                text.append(
                        data[i]
                );

                text.append(
                        "\n\n"
                );
            }
        }

        txtRank.setText(
                text.toString()
        );
    }

    // =============================
    // main
    // =============================
    public static void main(
            String[] args) {

        String host =
                (args.length > 0)
                        ? args[0]
                        : "127.0.0.1";

        SwingUtilities
                .invokeLater(() -> {

                    try {

                        new HW4_RankClient(
                                host
                        ).setVisible(
                                true
                        );

                    } catch (
                            IOException e) {

                        JOptionPane
                                .showMessageDialog(
                                    null,
                                    "無法進入遊戲："
                                    + e.getMessage()
                                );
                    }
                });
    }
}


// =============================
// 骰子 JPanel
// =============================
class RankDicePanel extends JPanel {

    private int value = 1;

    private final Color color;

    RankDicePanel(Color color) {

        this.color = color;

        setPreferredSize(
                new Dimension(
                        90,
                        90
                )
        );
    }

    void setValue(int value) {

        this.value = value;

        repaint();
    }

    int getValue() {

        return value;
    }

    @Override
    protected void paintComponent(
            Graphics g) {

        super.paintComponent(g);

        Graphics2D g2 =
                (Graphics2D) g;

        g2.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON
        );

        int w =
                getWidth() - 10;

        int h =
                getHeight() - 10;

        g2.setColor(
                Color.WHITE
        );

        g2.fillRoundRect(
                5,
                5,
                w,
                h,
                20,
                20
        );

        g2.setColor(color);

        g2.setStroke(
                new BasicStroke(3)
        );

        g2.drawRoundRect(
                5,
                5,
                w,
                h,
                20,
                20
        );

        int L =
                5 + w / 4;

        int M =
                5 + w / 2;

        int R =
                5 + w * 3 / 4;

        int T =
                5 + h / 4;

        int C =
                5 + h / 2;

        int B =
                5 + h * 3 / 4;

        int[][][] pips = {

            {},

            {{M, C}},

            {
                {L, T},
                {R, B}
            },

            {
                {L, T},
                {M, C},
                {R, B}
            },

            {
                {L, T},
                {R, T},
                {L, B},
                {R, B}
            },

            {
                {L, T},
                {R, T},
                {M, C},
                {L, B},
                {R, B}
            },

            {
                {L, T},
                {R, T},
                {L, C},
                {R, C},
                {L, B},
                {R, B}
            }
        };

        int radius =
                w / 10;

        for (int[] p :
                pips[value]) {

            g2.fillOval(
                    p[0] - radius,
                    p[1] - radius,
                    radius * 2,
                    radius * 2
            );
        }
    }
}