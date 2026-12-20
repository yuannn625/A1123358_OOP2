package ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import shared.Task;

/** 新增或編輯任務的表單。編輯時固定保留開啟視窗當下的 Task 與 version。 */
public final class TaskDialog extends JDialog {
    private static final long serialVersionUID = 1L;

    private final JTextField titleField = new JTextField(20);
    private final JTextArea descriptionArea = new JTextArea(4, 20);
    private final JTextField assigneeField = new JTextField(20);
    private final JTextField dueDateField =
            new JTextField(LocalDate.now().plusDays(7).toString(), 20);
    private final JComboBox<Task.Status> statusBox =
            new JComboBox<Task.Status>(Task.Status.values());
    private final Task originalTask;
    private Task resultTask;

    /** 建立新增任務視窗。 */
    public TaskDialog(JFrame parent) {
        this(parent, null);
    }

    /**
     * 建立新增或編輯視窗。
     *
     * @param parent 父視窗
     * @param task 要編輯的原始正式任務；新增時傳入 null
     */
    public TaskDialog(JFrame parent, Task task) {
        super(parent, task == null ? "新增任務" : "編輯任務", true);
        originalTask = task;
        setSize(500, 440);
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
        statusBox.setRenderer(new StatusRenderer());

        JPanel fields = new JPanel(new GridLayout(5, 2, 12, 12));
        fields.setBackground(Color.WHITE);
        fields.setBorder(BorderFactory.createEmptyBorder(8, 24, 12, 24));
        fields.add(new JLabel("任務名稱 *"));
        fields.add(titleField);
        fields.add(new JLabel("任務說明"));
        fields.add(new JScrollPane(descriptionArea));
        fields.add(new JLabel("負責人 *"));
        fields.add(assigneeField);
        fields.add(new JLabel("截止日期 * (yyyy-MM-dd)"));
        fields.add(dueDateField);
        fields.add(new JLabel("任務狀態"));
        fields.add(statusBox);
        add(fields, BorderLayout.CENTER);

        if (task == null) {
            statusBox.setSelectedItem(Task.Status.TODO);
            statusBox.setEnabled(false);
        } else {
            titleField.setText(task.getTitle());
            descriptionArea.setText(task.getDescription());
            assigneeField.setText(task.getAssignee());
            dueDateField.setText(task.getDueDate().toString());
            statusBox.setSelectedItem(task.getStatus());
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

        saveButton.addActionListener(event -> saveTask());
        cancelButton.addActionListener(event -> dispose());
    }

    private void saveTask() {
        String title = titleField.getText().trim();
        String description = descriptionArea.getText().trim();
        String assignee = assigneeField.getText().trim();
        String dateText = dueDateField.getText().trim();
        if (title.isEmpty() || assignee.isEmpty() || dateText.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this, "請填寫任務名稱、負責人和截止日期！", "資料不完整",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        try {
            LocalDate dueDate = LocalDate.parse(dateText);
            if (originalTask == null) {
                resultTask = Task.newDraft(title, description, assignee, dueDate);
            } else {
                Task.Status status = (Task.Status) statusBox.getSelectedItem();
                resultTask = originalTask.withEditedContent(
                        title, description, assignee, dueDate, status);
            }
            dispose();
        } catch (DateTimeParseException exception) {
            JOptionPane.showMessageDialog(
                    this, "日期格式錯誤，請使用 yyyy-MM-dd，例如 2026-12-18。",
                    "日期錯誤", JOptionPane.WARNING_MESSAGE);
        } catch (IllegalArgumentException exception) {
            JOptionPane.showMessageDialog(
                    this, exception.getMessage(), "資料錯誤", JOptionPane.WARNING_MESSAGE);
        }
    }

    /** @return 使用者確認後建立的 Task；取消時為 null */
    public Task getTask() {
        return resultTask;
    }

    private static final class StatusRenderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focus) {
            Component component = super.getListCellRendererComponent(
                    list, value, index, selected, focus);
            if (value instanceof Task.Status) {
                setText(((Task.Status) value).getDisplayName());
            }
            return component;
        }
    }
}
