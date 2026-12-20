package ui;

import client.NetworkClient;
import client.TaskEventListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import shared.Message;
import shared.Task;

/** 系統登入畫面；姓名、主機與 Port 均由使用者自由輸入。 */
public final class LoginFrame extends JFrame implements TaskEventListener {
    private static final long serialVersionUID = 1L;
    private static final int DEFAULT_PORT = 5000;

    private final transient NetworkClient networkClient;
    private final JTextField nameField = new JTextField(16);
    private final JTextField hostField = new JTextField("127.0.0.1", 16);
    private final JTextField portField = new JTextField(String.valueOf(DEFAULT_PORT), 16);
    private final JButton connectButton = new JButton("連線登入");
    private final JLabel statusLabel = new JLabel("請輸入連線資訊", JLabel.CENTER);
    private transient List<Task> initialTasks = List.of();
    private boolean connecting;
    private boolean transferringToMain;

    /** 使用新的 NetworkClient 建立登入畫面。 */
    public LoginFrame() {
        this(new NetworkClient(), "127.0.0.1", DEFAULT_PORT, "");
    }

    /** 供登出返回或重新輸入時沿用同一個 Client 與連線資料。 */
    LoginFrame(NetworkClient client, String host, int port, String username) {
        networkClient = client;
        hostField.setText(host);
        portField.setText(String.valueOf(port));
        nameField.setText(username);

        setTitle("多人協作待辦事項管理系統 - 連線設定");
        setSize(470, 370);
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLocationRelativeTo(null);
        getContentPane().setBackground(Color.WHITE);
        setLayout(new BorderLayout(0, 14));

        JLabel title = new JLabel("多人協作待辦事項管理系統", JLabel.CENTER);
        title.setFont(new Font("Dialog", Font.BOLD, 22));
        title.setForeground(new Color(38, 72, 108));
        title.setBorder(BorderFactory.createEmptyBorder(24, 10, 0, 10));
        add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridLayout(3, 2, 12, 16));
        form.setBackground(Color.WHITE);
        form.setBorder(BorderFactory.createEmptyBorder(16, 36, 10, 36));
        form.add(new JLabel("使用者姓名："));
        form.add(nameField);
        form.add(new JLabel("伺服器 IP / 主機："));
        form.add(hostField);
        form.add(new JLabel("Port："));
        form.add(portField);
        add(form, BorderLayout.CENTER);

        connectButton.setBackground(new Color(61, 128, 196));
        connectButton.setForeground(Color.WHITE);
        connectButton.setOpaque(true);
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 10));
        buttonPanel.setBackground(new Color(246, 249, 253));
        buttonPanel.add(connectButton);
        statusLabel.setForeground(new Color(100, 111, 126));
        JPanel south = new JPanel(new BorderLayout());
        south.add(statusLabel, BorderLayout.NORTH);
        south.add(buttonPanel, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);

        // 【設計模式二：Observer Pattern】【Register】登入畫面監聽連線生命週期。
        networkClient.addListener(this);
        connectButton.addActionListener(event -> startConnection());
        nameField.addActionListener(event -> startConnection());
        portField.addActionListener(event -> startConnection());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                networkClient.removeListener(LoginFrame.this);
                networkClient.disconnect();
                dispose();
            }
        });
    }

    private void startConnection() {
        if (connecting || networkClient.isConnected()) {
            return;
        }
        String username = nameField.getText().trim();
        String host = hostField.getText().trim();
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException exception) {
            showInputError("Port 必須是 1～65535 的整數。");
            return;
        }
        if (username.isEmpty()) {
            showInputError("使用者姓名不可空白。");
            return;
        }
        if (host.isEmpty()) {
            showInputError("伺服器 IP 或主機名稱不可空白。");
            return;
        }

        nameField.setText(username);
        hostField.setText(host);
        portField.setText(String.valueOf(port));
        connecting = true;
        initialTasks = List.of();
        setInputsEnabled(false);
        statusLabel.setText("連線、登入及同步中……");
        try {
            networkClient.connect(host, port, username);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            connecting = false;
            setInputsEnabled(true);
            showInputError(exception.getMessage());
        }
    }

    private void setInputsEnabled(boolean enabled) {
        nameField.setEnabled(enabled);
        hostField.setEnabled(enabled);
        portField.setEnabled(enabled);
        connectButton.setEnabled(enabled);
    }

    private void showInputError(String message) {
        JOptionPane.showMessageDialog(
                this, message, "無法登入", JOptionPane.WARNING_MESSAGE);
    }

    @Override
    public void onTasksUpdated(List<Task> tasks) {
        initialTasks = new ArrayList<Task>(tasks);
    }

    @Override
    public void onConnectionChanged(boolean connected) {
        if (!connected) {
            if (!transferringToMain) {
                connecting = false;
                setInputsEnabled(true);
                statusLabel.setText("未連線，可重新嘗試");
            }
            return;
        }

        transferringToMain = true;
        connecting = false;
        String host = hostField.getText().trim();
        int port = Integer.parseInt(portField.getText().trim());
        String username = nameField.getText().trim();
        // 【設計模式二：Observer Pattern】【Unregister】切換視窗前移除舊 Observer。
        networkClient.removeListener(this);
        MainFrame mainFrame = new MainFrame(
                networkClient, host, port, username, initialTasks);
        mainFrame.setVisible(true);
        dispose();
    }

    @Override
    public void onCommandResult(Message message) {
        if (message.getType() == Message.Type.ERROR && connecting) {
            statusLabel.setText("登入失敗");
            JOptionPane.showMessageDialog(
                    this, message.getMessage(), "登入失敗", JOptionPane.ERROR_MESSAGE);
        }
    }

    @Override
    public void onError(String message) {
        if (!transferringToMain) {
            JOptionPane.showMessageDialog(
                    this, message, "連線錯誤", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** GUI 啟動入口。 */
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new LoginFrame().setVisible(true));
    }
}
