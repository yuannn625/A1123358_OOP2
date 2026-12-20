package ui;

import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import javax.swing.*;
import shared.Task;

public class TaskDialog extends JDialog {
    private JTextField titleField = new JTextField(20);
    private JTextArea descriptionArea = new JTextArea(4, 20);
    private JComboBox<String> assigneeBox = new JComboBox<>(new String[]{"陳冠智", "王新語", "葉于安"});
    private JTextField dueDateField = new JTextField(LocalDate.now().plusDays(7).toString(), 20);
    private JComboBox<Task.Status> statusBox = new JComboBox<>(Task.Status.values());
    private Task originalTask;
    private Task resultTask;

    public TaskDialog(JFrame parent) {
        this(parent, (Task) null);
    }

    public TaskDialog(JFrame parent, Task task) {
        super(parent, task == null ? "新增任務" : "編輯任務", true);
        originalTask = task;
        setSize(480, 430);
        setLocationRelativeTo(parent);
        setLayout(new BorderLayout(0, 8));
        getContentPane().setBackground(Color.WHITE);

        JLabel heading = new JLabel(task == null ? "新增任務" : "編輯任務", JLabel.CENTER);
        heading.setFont(new Font("Dialog", Font.BOLD, 21));
        heading.setForeground(new Color(38, 72, 108));
        heading.setBorder(BorderFactory.createEmptyBorder(16, 10, 8, 10));
        add(heading, BorderLayout.NORTH);

        descriptionArea.setLineWrap(true);
        descriptionArea.setWrapStyleWord(true);
        statusBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof Task.Status) setText(((Task.Status) value).getDisplayName());
                return this;
            }
        });

        JPanel fields = new JPanel(new GridLayout(5, 2, 12, 12));
        fields.setBackground(Color.WHITE);
        fields.setBorder(BorderFactory.createEmptyBorder(8, 24, 12, 24));
        fields.add(new JLabel("任務名稱 *"));
        fields.add(titleField);
        fields.add(new JLabel("任務說明"));
        fields.add(new JScrollPane(descriptionArea));
        fields.add(new JLabel("負責人 *"));
        fields.add(assigneeBox);
        fields.add(new JLabel("截止日期 * (yyyy-MM-dd)"));
        fields.add(dueDateField);
        fields.add(new JLabel("任務狀態"));
        fields.add(statusBox);
        add(fields, BorderLayout.CENTER);

        if (task != null) {
            titleField.setText(task.getTitle());
            descriptionArea.setText(task.getDescription());
            assigneeBox.setSelectedItem(task.getAssignee());
            if (task.getDueDate() != null) dueDateField.setText(task.getDueDate().toString());
            statusBox.setSelectedItem(task.getStatus());
        } else {
            statusBox.setSelectedItem(Task.Status.TODO);
            statusBox.setEnabled(false); // 新任務固定為「未開始」
        }

        JButton saveButton = new JButton("儲存");
        saveButton.setOpaque(true);
        saveButton.setBackground(new Color(61, 128, 196));
        saveButton.setForeground(Color.WHITE);
        JButton cancelButton = new JButton("取消");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 10));
        buttons.setBackground(new Color(246, 249, 253));
        buttons.setBorder(BorderFactory.createEmptyBorder(0, 10, 6, 15));
        buttons.add(cancelButton);
        buttons.add(saveButton);
        add(buttons, BorderLayout.SOUTH);

        saveButton.addActionListener(e -> {
            String title = titleField.getText().trim();
            String description = descriptionArea.getText().trim();
            String assignee = (String) assigneeBox.getSelectedItem();
            String dateText = dueDateField.getText().trim();
            if (title.isEmpty() || dateText.isEmpty()) {
                JOptionPane.showMessageDialog(this, "請填寫任務名稱和截止日期！");
                return;
            }
            try {
                LocalDate date = LocalDate.parse(dateText);
                if (originalTask == null) {
                    resultTask = Task.newDraft(title, description, assignee, date);
                } else {
                    resultTask = originalTask.withEditedContent(title, description,
                        assignee, date, (Task.Status) statusBox.getSelectedItem());
                }
                dispose();
            } catch (DateTimeParseException ex) {
                JOptionPane.showMessageDialog(this, "日期格式錯誤，請使用 yyyy-MM-dd，例如 2026-12-18。");
            }
        });
        cancelButton.addActionListener(e -> dispose());
    }

    // 保留原先的呼叫方式，避免其他既有程式無法編譯。
    public TaskDialog(JFrame parent, String taskName, String assignee) {
        this(parent);
        titleField.setText(taskName);
        assigneeBox.setSelectedItem(assignee);
    }

    public Task getTask() { return resultTask; }
}
