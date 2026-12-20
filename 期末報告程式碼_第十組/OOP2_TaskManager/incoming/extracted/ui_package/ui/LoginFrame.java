package ui;

import java.awt.*;
import javax.swing.*;

public class LoginFrame extends JFrame {
    private JComboBox<String> nameBox = new JComboBox<>(new String[]{"請選擇成員", "陳冠智", "王新語", "葉于安"});
    private JTextField ipField = new JTextField("127.0.0.1", 16);
    private JTextField portField = new JTextField("2525", 16);

    public LoginFrame() {
        setTitle("多人協作待辦事項管理系統 - 連線設定");
        setSize(460, 365);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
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
        form.add(new JLabel("成員身分："));
        form.add(nameBox);
        form.add(new JLabel("伺服器 IP："));
        form.add(ipField);
        form.add(new JLabel("Port："));
        form.add(portField);
        add(form, BorderLayout.CENTER);

        JButton demoButton = new JButton("進入展示模式");
        demoButton.setBackground(new Color(61, 128, 196));
        demoButton.setForeground(Color.WHITE);
        demoButton.setOpaque(true);
        JButton connectButton = new JButton("正式連線（待整合）");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 10));
        buttons.setBackground(new Color(246, 249, 253));
        buttons.add(demoButton);
        buttons.add(connectButton);
        JLabel note = new JLabel("展示模式的任務只存在本機，不會儲存到伺服器。", JLabel.CENTER);
        note.setForeground(new Color(100, 111, 126));
        JPanel south = new JPanel(new BorderLayout());
        south.add(note, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);

        demoButton.addActionListener(e -> {
            if (nameBox.getSelectedIndex() == 0) {
                JOptionPane.showMessageDialog(this, "請先選擇成員身分！");
                return;
            }
            MainFrame mainFrame = new MainFrame((String) nameBox.getSelectedItem());
            mainFrame.setVisible(true);
            dispose();
        });

        connectButton.addActionListener(e -> {
            if (nameBox.getSelectedIndex() == 0 || ipField.getText().trim().isEmpty()
                    || portField.getText().trim().isEmpty()) {
                JOptionPane.showMessageDialog(this, "請先填寫所有連線資訊！");
                return;
            }
            try {
                int port = Integer.parseInt(portField.getText().trim());
                if (port < 1 || port > 65535) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Port 必須是 1～65535 的整數。");
                return;
            }
            JOptionPane.showMessageDialog(this,
                "目前只有 UI，正式 Socket 連線由網路組員整合後才能使用。\n尚未連線成功。");
        });
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new LoginFrame().setVisible(true));
    }
}
