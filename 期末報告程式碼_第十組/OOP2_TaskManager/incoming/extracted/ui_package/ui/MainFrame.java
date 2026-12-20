package ui;

import java.awt.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import shared.Task;

public class MainFrame extends JFrame {
    // 外觀只使用原生 Swing，沒有額外安裝套件。
    private final Color blue = new Color(61, 128, 196);
    private final Color dark = new Color(38, 72, 108);
    private final Color light = new Color(245, 249, 253);

    DefaultTableModel model;
    JTable table;
    List<Task> currentTasks = new ArrayList<>();
    JLabel totalLabel, todoLabel, progressLabel, doneLabel;
    JLabel userLabel, connectionLabel;
    CardLayout taskCardLayout;
    JPanel taskCardPanel;
    JLabel detailName;
    JLabel detailOwner;
    JLabel detailDate;
    JLabel detailStatus;
    JLabel detailId;
    JLabel detailVersion;
    JLabel detailCreated;
    JLabel detailUpdated;
    JTextArea detailDescription;
    JPanel detailPanel;
    JPanel detailCards;
    CardLayout detailCardLayout;
    JComboBox<String> scopeBox;
    JComboBox<String> statusBox;
    JTextField searchField;
    TableRowSorter<DefaultTableModel> sorter;
    JProgressBar progressBar;
    JLabel percentLabel;
    private String currentUser;
    private boolean demoMode = true; // 本機展示，不代表 Server 已連線。
    private boolean busy = false;
    private boolean connected = false;
    private JButton addButton, editButton, deleteButton, reconnectButton;
    private Runnable reconnectAction; // 網路組員可以設定真正的重新連線動作。

    public MainFrame() { this("陳冠智"); }

    public MainFrame(String username) {
        currentUser = username;
        setTitle("多人協作待辦事項管理系統 - 任務清單");
        setSize(1020, 770);
        setMinimumSize(new Dimension(850, 650));
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(0, 10));
        getContentPane().setBackground(Color.WHITE);

        // ---------- 上方：標題、狀態、統計 ----------
        JLabel title = new JLabel("任務清單");
        title.setFont(new Font("Dialog", Font.BOLD, 24));
        title.setForeground(dark);
        userLabel = new JLabel();
        connectionLabel = new JLabel();
        // 使用者與連線狀態上下排列，避免全部擠在標題右側同一行。
        JPanel identityPanel = new JPanel();
        identityPanel.setBackground(Color.WHITE);
        identityPanel.setLayout(new BoxLayout(identityPanel, BoxLayout.Y_AXIS));
        userLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);
        connectionLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);
        userLabel.setForeground(dark);
        identityPanel.add(userLabel);
        identityPanel.add(Box.createVerticalStrut(5));
        identityPanel.add(connectionLabel);

        JPanel infoPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 6));
        infoPanel.setBackground(Color.WHITE);
        infoPanel.add(identityPanel);
        reconnectButton = new JButton("重新連線");
        reconnectButton.setVisible(false); // 展示模式隱藏，真正斷線後才顯示。
        reconnectButton.setEnabled(false);
        reconnectButton.addActionListener(e -> {
            if (reconnectAction != null && !busy) reconnectAction.run();
        });
        infoPanel.add(reconnectButton);

        JPanel heading = new JPanel(new BorderLayout());
        heading.setBackground(Color.WHITE);
        heading.setBorder(BorderFactory.createEmptyBorder(14, 20, 2, 20));
        heading.add(title, BorderLayout.WEST);
        heading.add(infoPanel, BorderLayout.EAST);

        totalLabel = new JLabel();
        todoLabel = new JLabel();
        progressLabel = new JLabel();
        doneLabel = new JLabel();
        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(false); // 不在進度條裡擠入文字。
        progressBar.setForeground(blue);
        progressBar.setPreferredSize(new Dimension(135, 11));
        JPanel stats = new JPanel(new FlowLayout(FlowLayout.LEFT, 22, 8));
        stats.setBackground(light);
        stats.setBorder(BorderFactory.createEmptyBorder(3, 13, 3, 13));
        stats.add(totalLabel);
        stats.add(todoLabel);
        stats.add(progressLabel);
        stats.add(doneLabel);
        // 進度條移到搜尋列右側，統計列只保留四個數字。

        searchField = new JTextField(15);
        scopeBox = new JComboBox<>(new String[]{"全部任務", "我的任務"});
        statusBox = new JComboBox<>(new String[]{"全部狀態", "未開始", "進行中", "已完成"});
        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 9));
        filters.setBackground(Color.WHITE);
        filters.add(new JLabel("搜尋："));
        filters.add(searchField);
        filters.add(new JLabel("範圍："));
        filters.add(scopeBox);
        filters.add(new JLabel("狀態："));
        filters.add(statusBox);

        // 搜尋列右側放小型完成率，視覺上不再穿插於四個統計數字之間。
        percentLabel = new JLabel("0%");
        percentLabel.setForeground(dark);
        JPanel completionPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 7, 11));
        completionPanel.setBackground(Color.WHITE);
        completionPanel.add(new JLabel("完成率"));
        completionPanel.add(progressBar);
        completionPanel.add(percentLabel);

        JPanel searchRow = new JPanel(new BorderLayout());
        searchRow.setBackground(Color.WHITE);
        searchRow.add(filters, BorderLayout.WEST);
        searchRow.add(completionPanel, BorderLayout.EAST);

        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(Color.WHITE);
        top.add(heading, BorderLayout.NORTH);
        top.add(stats, BorderLayout.CENTER);
        top.add(searchRow, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        // ---------- 中間：表格及任務詳細資料 ----------
        String[] columns = {"編號", "任務名稱", "負責人", "截止日期", "狀態"};
        model = new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
        table = new JTable(model);
        table.setRowHeight(29);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setGridColor(new Color(232, 238, 245));
        table.setSelectionBackground(new Color(220, 236, 250));
        table.setSelectionForeground(Color.BLACK);
        table.getTableHeader().setBackground(new Color(227, 237, 248));
        table.getTableHeader().setFont(new Font("Dialog", Font.BOLD, 13));
        sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);

        taskCardLayout = new CardLayout();
        taskCardPanel = new JPanel(taskCardLayout);
        taskCardPanel.add(new JScrollPane(table), "TABLE");
        taskCardPanel.add(new JLabel("目前沒有任務", JLabel.CENTER), "EMPTY");
        taskCardPanel.add(new JLabel("找不到符合條件的任務", JLabel.CENTER), "NO_RESULT");

        // ---------- 任務內容：分欄顯示，比把所有資訊塞進文字框更容易閱讀 ----------
        detailName = new JLabel("請先選擇一筆任務");
        detailName.setFont(new Font("Dialog", Font.BOLD, 18));
        detailName.setForeground(dark);

        detailOwner = new JLabel("－");
        detailDate = new JLabel("－");
        detailStatus = new JLabel("－");
        detailId = new JLabel("－");
        detailVersion = new JLabel("－");
        detailCreated = new JLabel("－");
        detailUpdated = new JLabel("－");

        JPanel basicInfo = new JPanel(new GridLayout(1, 3, 14, 0));
        basicInfo.setBackground(light);
        basicInfo.add(detailField("負責人", detailOwner));
        basicInfo.add(detailField("截止日期", detailDate));
        basicInfo.add(detailField("任務狀態", detailStatus));

        detailDescription = new JTextArea("請點選上方任務查看詳細內容。");
        detailDescription.setEditable(false);
        detailDescription.setFocusable(false);
        detailDescription.setLineWrap(true);
        detailDescription.setWrapStyleWord(true);
        detailDescription.setRows(2);
        detailDescription.setFont(new Font("Dialog", Font.PLAIN, 14));
        detailDescription.setBackground(Color.WHITE);
        detailDescription.setMargin(new Insets(8, 10, 8, 10));
        JScrollPane descriptionScroll = new JScrollPane(detailDescription);
        descriptionScroll.setBorder(BorderFactory.createLineBorder(new Color(220, 230, 240)));

        JPanel descriptionPanel = new JPanel(new BorderLayout(0, 5));
        descriptionPanel.setBackground(light);
        JLabel descriptionTitle = new JLabel("任務說明");
        descriptionTitle.setForeground(dark);
        descriptionTitle.setFont(new Font("Dialog", Font.BOLD, 13));
        descriptionPanel.add(descriptionTitle, BorderLayout.NORTH);
        descriptionPanel.add(descriptionScroll, BorderLayout.CENTER);

        JPanel metaInfo = new JPanel(new GridLayout(2, 2, 14, 6));
        metaInfo.setBackground(light);
        metaInfo.add(detailField("任務編號", detailId));
        metaInfo.add(detailField("版本", detailVersion));
        metaInfo.add(detailField("建立資訊", detailCreated));
        metaInfo.add(detailField("最後修改", detailUpdated));

        JPanel detailContent = new JPanel(new BorderLayout(0, 10));
        detailContent.setBackground(light);
        detailContent.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        detailContent.add(detailName, BorderLayout.NORTH);
        JPanel middleDetail = new JPanel(new BorderLayout(0, 10));
        middleDetail.setBackground(light);
        middleDetail.add(basicInfo, BorderLayout.NORTH);
        middleDetail.add(descriptionPanel, BorderLayout.CENTER);
        detailContent.add(middleDetail, BorderLayout.CENTER);
        detailContent.add(metaInfo, BorderLayout.SOUTH);

        detailPanel = new JPanel(new BorderLayout(0, 7));
        detailPanel.setBackground(Color.WHITE);
        detailPanel.setPreferredSize(new Dimension(0, 75));
        JLabel detailTitle = new JLabel("任務內容");
        detailTitle.setFont(new Font("Dialog", Font.BOLD, 16));
        detailTitle.setForeground(dark);
        detailPanel.add(detailTitle, BorderLayout.NORTH);

        // 未選取時只顯示一行提示；選取後才顯示完整欄位。
        JLabel detailHint = new JLabel("請先選擇一筆任務，以查看詳細內容。", JLabel.CENTER);
        detailHint.setFont(new Font("Dialog", Font.PLAIN, 14));
        detailHint.setForeground(new Color(112, 126, 141));
        detailHint.setOpaque(true);
        detailHint.setBackground(light);

        detailCardLayout = new CardLayout();
        detailCards = new JPanel(detailCardLayout);
        detailCards.add(detailHint, "HINT");
        detailCards.add(detailContent, "DETAIL");
        detailPanel.add(detailCards, BorderLayout.CENTER);

        JPanel mainPanel = new JPanel(new BorderLayout(0, 10));
        mainPanel.setBackground(Color.WHITE);
        mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 20));
        mainPanel.add(taskCardPanel, BorderLayout.CENTER);
        mainPanel.add(detailPanel, BorderLayout.SOUTH);
        add(mainPanel, BorderLayout.CENTER);

        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) showSelectedTask();
        });

        // ---------- 下方：新增、編輯、刪除 ----------
        addButton = new JButton("新增任務");
        editButton = new JButton("編輯任務");
        deleteButton = new JButton("刪除任務");
        addButton.setOpaque(true);
        addButton.setBackground(blue);
        addButton.setForeground(Color.WHITE);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 9));
        buttons.setBackground(light);
        buttons.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 18));
        buttons.add(addButton);
        buttons.add(editButton);
        buttons.add(deleteButton);
        add(buttons, BorderLayout.SOUTH);

        addButton.addActionListener(e -> {
            TaskDialog dialog = new TaskDialog(this);
            dialog.setVisible(true);
            Task task = dialog.getTask();
            if (task != null && !demoMode) {
                showOperationError("正式新增尚未接上網路組員的送出功能，任務未儲存。");
            } else if (task != null) {
                List<Task> next = new ArrayList<>(currentTasks);
                next.add(task);
                updateTasks(next);
                JOptionPane.showMessageDialog(this, "已新增到本機展示清單（尚未儲存到 Server）。");
            }
        });

        editButton.addActionListener(e -> {
            int index = getSelectedModelRow();
            if (index < 0) return;
            TaskDialog dialog = new TaskDialog(this, currentTasks.get(index));
            dialog.setVisible(true);
            Task updated = dialog.getTask();
            if (updated != null && !demoMode) {
                showOperationError("正式編輯尚未接上網路組員的送出功能，任務未儲存。");
            } else if (updated != null) {
                List<Task> next = new ArrayList<>(currentTasks);
                next.set(index, updated);
                updateTasks(next);
                JOptionPane.showMessageDialog(this, "已更新本機展示清單（尚未儲存到 Server）。");
            }
        });

        deleteButton.addActionListener(e -> {
            int index = getSelectedModelRow();
            if (index < 0) return;
            Task selected = currentTasks.get(index);
            int answer = JOptionPane.showConfirmDialog(this,
                "確定要刪除「" + selected.getTitle() + "」嗎？",
                "刪除確認", JOptionPane.YES_NO_OPTION);
            if (answer == JOptionPane.YES_OPTION && !demoMode) {
                showOperationError("正式刪除尚未接上網路組員的送出功能，任務未刪除。");
            } else if (answer == JOptionPane.YES_OPTION) {
                List<Task> next = new ArrayList<>(currentTasks);
                next.remove(index);
                updateTasks(next);
                JOptionPane.showMessageDialog(this, "已從本機展示清單移除（Server 資料未變更）。");
            }
        });

        Runnable filterTasks = () -> {
            String keyword = searchField.getText().trim().toLowerCase();
            String scope = (String) scopeBox.getSelectedItem();
            String status = (String) statusBox.getSelectedItem();
            sorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
                @Override
                public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                    String name = entry.getStringValue(1).toLowerCase();
                    String owner = entry.getStringValue(2);
                    String taskStatus = entry.getStringValue(4);
                    boolean nameMatch = name.contains(keyword);
                    boolean ownerMatch = scope.equals("全部任務") || owner.equals(currentUser);
                    boolean statusMatch = status.equals("全部狀態") || taskStatus.equals(status);
                    return nameMatch && ownerMatch && statusMatch;
                }
            });
            updateEmptyView();
            showSelectedTask();
        };
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { filterTasks.run(); }
            @Override public void removeUpdate(DocumentEvent e) { filterTasks.run(); }
            @Override public void changedUpdate(DocumentEvent e) { filterTasks.run(); }
        });
        scopeBox.addActionListener(e -> filterTasks.run());
        statusBox.addActionListener(e -> filterTasks.run());

        setCurrentUser(currentUser);
        setConnectionStatus("展示模式（未連線）");
        updateActionButtons();
        updateTasks(List.of(
            Task.newDraft("完成期末報告", "完成 GUI 功能並整理操作畫面。", "陳冠智", LocalDate.of(2026, 12, 18)),
            Task.newDraft("測試網路連線", "測試 Socket 傳輸流程。", "王新語", LocalDate.of(2026, 12, 19))
        ));
        setVisible(true);
    }

    private int getSelectedModelRow() {
        int row = table.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "請先選擇一筆任務！");
            return -1;
        }
        return table.convertRowIndexToModel(row);
    }

    // 同一種欄位排版重複使用，避免每個標籤都寫一大段 GUI 設定。
    private JPanel detailField(String heading, JLabel value) {
        JPanel field = new JPanel(new BorderLayout(0, 3));
        field.setBackground(light);
        JLabel title = new JLabel(heading);
        title.setFont(new Font("Dialog", Font.PLAIN, 12));
        title.setForeground(new Color(112, 126, 141));
        value.setFont(new Font("Dialog", Font.PLAIN, 14));
        value.setForeground(dark);
        field.add(title, BorderLayout.NORTH);
        field.add(value, BorderLayout.CENTER);
        return field;
    }

    private void showSelectedTask() {
        int row = table.getSelectedRow();
        if (row < 0) {
            detailCardLayout.show(detailCards, "HINT");
            detailPanel.setPreferredSize(new Dimension(0, 75));
            detailPanel.revalidate();
            detailName.setText("請先選擇一筆任務");
            detailOwner.setText("－");
            detailDate.setText("－");
            detailStatus.setText("－");
            detailId.setText("－");
            detailVersion.setText("－");
            detailCreated.setText("－");
            detailUpdated.setText("－");
            detailDescription.setText("請點選上方任務查看詳細內容。");
            return;
        }
        int index = table.convertRowIndexToModel(row);
        if (index < 0 || index >= currentTasks.size()) return;
        detailCardLayout.show(detailCards, "DETAIL");
        detailPanel.setPreferredSize(new Dimension(0, 300));
        detailPanel.revalidate();
        Task task = currentTasks.get(index);
        detailName.setText(task.getTitle());
        detailOwner.setText(task.getAssignee());
        detailDate.setText(task.getDueDate().toString());
        detailStatus.setText(task.getStatus().getDisplayName());
        detailDescription.setText(task.getDescription().isEmpty() ? "（沒有填寫任務說明）" : task.getDescription());
        detailDescription.setCaretPosition(0);
        detailId.setText(task.getId() == null ? "草稿（尚未建立）" : task.getId());
        detailVersion.setText(String.valueOf(task.getVersion()));
        detailCreated.setText((task.getCreatedBy() == null ? "尚無資料" : task.getCreatedBy())
            + " / " + (task.getCreatedAt() == null ? "尚無資料" : task.getCreatedAt().toString().replace('T', ' ')));
        detailUpdated.setText((task.getUpdatedBy() == null ? "尚無資料" : task.getUpdatedBy())
            + " / " + (task.getUpdatedAt() == null ? "尚無資料" : task.getUpdatedAt().toString().replace('T', ' ')));
    }

    // 網路組員以後收到最新任務清單，可以呼叫這個方法更新畫面。
    public void updateTasks(List<Task> tasks) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> updateTasks(tasks));
            return;
        }
        currentTasks = new ArrayList<>(tasks);
        table.clearSelection();
        model.setRowCount(0);
        for (Task task : currentTasks) {
            model.addRow(new Object[]{
                task.getId() == null ? "草稿" : task.getId(),
                task.getTitle(), task.getAssignee(),
                task.getDueDate(), task.getStatus().getDisplayName()
            });
        }
        updateStatistics();
        updateEmptyView();
        showSelectedTask();
    }

    public void updateStatistics() {
        int todo = 0, progress = 0, done = 0;
        for (Task task : currentTasks) {
            switch (task.getStatus()) {
                case TODO: todo++; break;
                case IN_PROGRESS: progress++; break;
                case DONE: done++; break;
            }
        }
        totalLabel.setText("全部任務：" + currentTasks.size());
        todoLabel.setText("未開始：" + todo);
        progressLabel.setText("進行中：" + progress);
        doneLabel.setText("已完成：" + done);
        int percent = currentTasks.isEmpty() ? 0 : done * 100 / currentTasks.size();
        progressBar.setValue(percent);
        percentLabel.setText(percent + "%");
    }

    public void setCurrentUser(String username) {
        currentUser = username;
        userLabel.setText("使用者：" + username);
    }

    public void setConnectionStatus(String status) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setConnectionStatus(status));
            return;
        }
        connectionLabel.setText("連線：" + status);
        connectionLabel.setForeground(status.contains("已連線") && !status.contains("未連線")
            ? new Color(24, 128, 75) : new Color(149, 91, 38));
    }

    // 網路組員接上 Socket 後呼叫：false 表示斷線，清單仍可供查看。
    public void setConnected(boolean value) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setConnected(value));
            return;
        }
        connected = value;
        demoMode = false;
        setConnectionStatus(value ? "已連線" : "已斷線");
        updateActionButtons();
    }

    // 等待伺服器回應期間，禁止重複送出新增、修改及刪除。
    public void setBusy(boolean value) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setBusy(value));
            return;
        }
        busy = value;
        updateActionButtons();
    }

    private void updateActionButtons() {
        boolean enabled = !busy && (demoMode || connected);
        addButton.setEnabled(enabled);
        editButton.setEnabled(enabled);
        deleteButton.setEnabled(enabled);
        // 展示模式以及已連線時不顯示；正式斷線時才提供重新連線。
        reconnectButton.setVisible(!demoMode && !connected);
        reconnectButton.setEnabled(!busy && !demoMode && !connected && reconnectAction != null);
    }

    // 網路組員設定重新連線的工作，不必改動主畫面按鈕。
    public void setReconnectAction(Runnable action) {
        reconnectAction = action;
        updateActionButtons();
    }

    // 網路組員根據 Server 回應選擇相應提示，避免失敗被誤報為成功。
    public void showOperationSuccess(String message) {
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
            this, message, "操作成功", JOptionPane.INFORMATION_MESSAGE));
    }

    public void showOperationError(String message) {
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
            this, message, "操作失敗", JOptionPane.ERROR_MESSAGE));
    }

    public void showVersionConflict() {
        showOperationError("這筆任務已由其他成員修改，請重新載入最新任務後再編輯。");
    }

    public void showTaskNotFound() {
        showOperationError("這筆任務已被刪除或不存在，請重新載入最新清單。");
    }

    public void showConnectionFailed() {
        showOperationError("無法連線伺服器，請檢查 IP、Port 與伺服器是否啟動。");
    }

    public void showSaveUncertain() {
        showOperationError("儲存途中連線中斷，結果尚未確認。重新連線後請先查看任務清單，不要直接重送。");
    }

    public void updateEmptyView() {
        if (currentTasks.isEmpty()) {
            taskCardLayout.show(taskCardPanel, "EMPTY");
        } else if (table.getRowCount() == 0) {
            taskCardLayout.show(taskCardPanel, "NO_RESULT");
        } else {
            taskCardLayout.show(taskCardPanel, "TABLE");
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new MainFrame());
    }
}
