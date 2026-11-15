import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayDeque;
import java.util.Random;

public class hw0918_AnimatedDiceSimulator extends JFrame {
    private final JLabel statusLabel = new JLabel("", SwingConstants.CENTER);
    private final JLabel historyLabel = new JLabel("", SwingConstants.CENTER);
    private final JButton rollButton = new JButton("擲骰子 (R)");
    private final JButton resetButton = new JButton("重新開始");
    private final DiceFace dice = new DiceFace();
    private final Random random = new Random();
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final Timer animation = new Timer(65, e -> nextFrame());
    private int count, total, frame;

    public hw0918_AnimatedDiceSimulator() {
        super("動畫骰子模擬器");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        statusLabel.setFont(new Font("Dialog", Font.PLAIN, 18));
        add(statusLabel, BorderLayout.NORTH);
        add(dice, BorderLayout.CENTER);

        JPanel buttons = new JPanel();
        buttons.add(rollButton);
        buttons.add(resetButton);
        JPanel controls = new JPanel(new BorderLayout());
        controls.add(historyLabel, BorderLayout.NORTH);
        controls.add(buttons, BorderLayout.SOUTH);
        add(controls, BorderLayout.SOUTH);

        // 按鈕、點骰面和鍵盤共用相同的擲骰流程。
        rollButton.addActionListener(e -> startRoll());
        resetButton.addActionListener(e -> resetGame());
        dice.setToolTipText("點一下骰面即可擲骰");
        dice.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        dice.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) startRoll();
            }
        });
        JRootPane root = getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_R, 0, true), "roll");
        root.getActionMap().put("roll", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { startRoll(); }
        });

        resetGame();
        pack();
        setLocationRelativeTo(null);
    }

    private void startRoll() {
        if (animation.isRunning()) return;
        frame = 0;
        rollButton.setEnabled(false);
        resetButton.setEnabled(false);
        rollButton.setText("擲骰中…");
        animation.start();
    }

    private void nextFrame() {
        frame++;
        dice.value = random.nextInt(6) + 1;
        dice.angle = Math.sin(frame * 0.9) * 0.32;
        // 只有最後一格才算正式結果。
        if (frame == 12) {
            animation.stop();
            dice.angle = 0;
            count++;
            total += dice.value;
            if (history.size() == 5) history.removeFirst();
            history.addLast(String.valueOf(dice.value));
            updateLabels();
            rollButton.setText("擲骰子 (R)");
            rollButton.setEnabled(true);
            resetButton.setEnabled(true);
        }
        dice.repaint();
    }

    private void resetGame() {
        count = 0;
        total = 0;
        history.clear();
        dice.value = 0;
        dice.angle = 0;
        dice.repaint();
        updateLabels();
        resetButton.setEnabled(false);
    }

    private void updateLabels() {
        double average = count == 0 ? 0 : (double) total / count;
        statusLabel.setText(String.format("已擲 %d 次，總和 %d，平均 %.2f", count, total, average));
        historyLabel.setText("最近 5 次（舊 → 新）　" +
                (history.isEmpty() ? "尚無紀錄" : String.join("、", history)));
    }

    private static class DiceFace extends JPanel {
        private int value;
        private double angle;

        DiceFace() {
            setPreferredSize(new Dimension(420, 205));
            setBackground(new Color(236, 241, 245));
        }

        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D pen = (Graphics2D) g.create();
            pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            pen.translate(getWidth() / 2, getHeight() / 2);
            pen.rotate(angle);
            pen.setColor(Color.WHITE);
            pen.fillRoundRect(-55, -55, 110, 110, 22, 22);
            pen.setColor(Color.DARK_GRAY);
            pen.drawRoundRect(-55, -55, 110, 110, 22, 22);
            if (value == 0) {
                pen.drawLine(-10, 0, 10, 0);
            } else {
                if (value == 1) pen.setColor(Color.RED);
                if (value == 6) pen.setColor(new Color(0, 130, 65));
                if (value % 2 == 1) dot(pen, 0, 0);
                if (value >= 2) { dot(pen, -31, -31); dot(pen, 31, 31); }
                if (value >= 4) { dot(pen, 31, -31); dot(pen, -31, 31); }
                if (value == 6) { dot(pen, -31, 0); dot(pen, 31, 0); }
            }
            pen.dispose();
        }

        private void dot(Graphics2D pen, int x, int y) {
            pen.fillOval(x - 8, y - 8, 16, 16);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new hw0918_AnimatedDiceSimulator().setVisible(true));
    }
}
