import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import javax.swing.*;
import javax.swing.border.*;

public class HW4_ChatClient extends JFrame {

    private JPanel chatPanel;
    private JScrollPane scrollPane;

    private JTextField txtMessage;
    private JButton btnSend;

    private BufferedReader in;
    private PrintWriter out;
    private Socket socket;

    private String userName;

    // Server 分配給自己的唯一編號
    private int myClientId = -1;

    public HW4_ChatClient(String host)
            throws IOException {

        super("HW4 聊天室");

        // 輸入使用者名稱
        userName = JOptionPane.showInputDialog(
                this,
                "請輸入你的名字："
        );

        if (userName == null ||
                userName.trim().isEmpty()) {

            userName = "匿名";
        }

        userName = userName.trim();

        setTitle(
                "HW4 聊天室 - " + userName
        );

        // 連接 Server
        socket = new Socket(host, 2525);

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

        // 把名字告訴 Server
        out.println(
                "JOIN\t" + userName
        );

        // 聊天區
        chatPanel = new JPanel();

        chatPanel.setLayout(
                new BoxLayout(
                        chatPanel,
                        BoxLayout.Y_AXIS
                )
        );

        chatPanel.setBackground(
                new Color(235, 240, 245)
        );

        scrollPane =
                new JScrollPane(chatPanel);

        scrollPane.setBorder(
                BorderFactory.createEmptyBorder()
        );

        scrollPane.getVerticalScrollBar()
                .setUnitIncrement(16);

        // 下方輸入區
        txtMessage = new JTextField();

        txtMessage.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.PLAIN,
                        16
                )
        );

        btnSend = new JButton("送出");

        JPanel bottomPanel =
                new JPanel(
                        new BorderLayout(5, 5)
                );

        bottomPanel.setBorder(
                BorderFactory.createEmptyBorder(
                        8, 8, 8, 8
                )
        );

        bottomPanel.add(
                txtMessage,
                BorderLayout.CENTER
        );

        bottomPanel.add(
                btnSend,
                BorderLayout.EAST
        );

        setLayout(new BorderLayout());

        add(
                scrollPane,
                BorderLayout.CENTER
        );

        add(
                bottomPanel,
                BorderLayout.SOUTH
        );

        // 按鈕送出
        btnSend.addActionListener(
                e -> sendMessage()
        );

        // Enter 送出
        txtMessage.addActionListener(
                e -> sendMessage()
        );

        // 背景接收 Server 訊息
        Thread receiver = new Thread(() -> {

            try {

                String data;

                while ((data = in.readLine()) != null) {

                    String received = data;

                    SwingUtilities.invokeLater(
                            () -> processMessage(received)
                    );
                }

            } catch (IOException e) {

                SwingUtilities.invokeLater(
                        () -> addSystemMessage(
                                "與伺服器的連線中斷"
                        )
                );
            }
        });

        receiver.start();

        // 關閉視窗
        addWindowListener(
                new WindowAdapter() {

                    @Override
                    public void windowClosing(
                            WindowEvent e) {

                        out.println("BYE");

                        try {

                            socket.close();

                        } catch (IOException ex) {

                            // 不另外處理
                        }
                    }
                }
        );

        setDefaultCloseOperation(
                JFrame.EXIT_ON_CLOSE
        );

        setSize(600, 600);

        setLocationRelativeTo(null);
    }

    // 處理 Server 訊息
    private void processMessage(String data) {

        // Server 告訴 Client 自己的 ID
        if (data.startsWith("ID\t")) {

            myClientId = Integer.parseInt(
                    data.substring(3)
            );

            return;
        }

        /*
         * MSG
         * ClientId
         * 名字
         * 訊息
         */
        if (data.startsWith("MSG\t")) {

            String[] parts =
                    data.split("\t", 4);

            if (parts.length == 4) {

                int senderId =
                        Integer.parseInt(parts[1]);

                String sender =
                        parts[2];

                String message =
                        parts[3];

                // 改用 ID 判斷是不是自己
                boolean isMe =
                        senderId == myClientId;

                addChatMessage(
                        sender,
                        message,
                        isMe
                );
            }

        } else if (data.startsWith("SYS\t")) {

            String message =
                    data.substring(4);

            addSystemMessage(message);
        }
    }

    // 顯示聊天訊息
    private void addChatMessage(
            String sender,
            String message,
            boolean isMe) {

        JPanel messageBlock =
                new JPanel();

        messageBlock.setLayout(
                new BoxLayout(
                        messageBlock,
                        BoxLayout.Y_AXIS
                )
        );

        messageBlock.setOpaque(false);

        JLabel nameLabel =
                new JLabel(sender);

        nameLabel.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.PLAIN,
                        12
                )
        );

        JTextArea bubble =
                new JTextArea(message);

        bubble.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.PLAIN,
                        16
                )
        );

        bubble.setEditable(false);
        bubble.setLineWrap(true);
        bubble.setWrapStyleWord(true);

        bubble.setBorder(
                new EmptyBorder(
                        8, 12, 8, 12
                )
        );

        if (isMe) {

            // 自己：綠色
            bubble.setBackground(
                    new Color(
                            180, 235, 120
                    )
            );

        } else {

            // 對方：白色
            bubble.setBackground(
                    Color.WHITE
            );
        }

        bubble.setMaximumSize(
                new Dimension(
                        350,
                        bubble.getPreferredSize()
                                .height + 20
                )
        );

        messageBlock.add(nameLabel);
        messageBlock.add(bubble);

        JPanel row = new JPanel();

        row.setLayout(
                new BoxLayout(
                        row,
                        BoxLayout.X_AXIS
                )
        );

        row.setOpaque(false);

        row.setBorder(
                BorderFactory.createEmptyBorder(
                        6, 10, 6, 10
                )
        );

        if (isMe) {

            // 自己靠右
            row.add(
                    Box.createHorizontalGlue()
            );

            row.add(messageBlock);

        } else {

            // 對方靠左
            row.add(messageBlock);

            row.add(
                    Box.createHorizontalGlue()
            );
        }

        chatPanel.add(row);

        chatPanel.revalidate();
        chatPanel.repaint();

        SwingUtilities.invokeLater(() -> {

            JScrollBar bar =
                    scrollPane
                            .getVerticalScrollBar();

            bar.setValue(
                    bar.getMaximum()
            );
        });
    }

    // 系統訊息
    private void addSystemMessage(
            String message) {

        JLabel systemLabel =
                new JLabel(
                        "【系統】" + message,
                        JLabel.CENTER
                );

        systemLabel.setForeground(
                Color.GRAY
        );

        systemLabel.setFont(
                new Font(
                        "Microsoft JhengHei",
                        Font.PLAIN,
                        13
                )
        );

        JPanel row =
                new JPanel(
                        new BorderLayout()
                );

        row.setOpaque(false);

        row.setBorder(
                BorderFactory.createEmptyBorder(
                        5, 5, 5, 5
                )
        );

        row.add(
                systemLabel,
                BorderLayout.CENTER
        );

        chatPanel.add(row);

        chatPanel.revalidate();
        chatPanel.repaint();
    }

    // 傳送訊息
    private void sendMessage() {

        String message =
                txtMessage
                        .getText()
                        .trim();

        if (message.isEmpty()) {
            return;
        }

        // 名字不用再傳
        // Server 已經知道這個 Client 是誰
        out.println(
                "SAY\t" + message
        );

        txtMessage.setText("");

        txtMessage.requestFocus();
    }

    public static void main(String[] args) {

        String host =
                (args.length > 0)
                        ? args[0]
                        : "127.0.0.1";

        SwingUtilities.invokeLater(() -> {

            try {

                new HW4_ChatClient(host)
                        .setVisible(true);

            } catch (IOException e) {

                JOptionPane.showMessageDialog(
                        null,
                        "無法連線，請先啟動 HW4_ChatServer"
                );
            }
        });
    }
}