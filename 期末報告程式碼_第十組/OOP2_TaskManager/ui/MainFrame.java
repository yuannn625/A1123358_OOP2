package ui;

import client.NetworkClient;
import client.TaskEventListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import shared.Message;
import shared.Task;

/** 正式任務主畫面，也是 NetworkClient 的具體 Observer。 */
public final class MainFrame extends JFrame implements TaskEventListener {
    private static final long serialVersionUID = 1L;
    private static final Color BLUE = new Color(61, 128, 196);
    private static final Color DARK = new Color(38, 72, 108);
    private static final Color LIGHT = new Color(245, 249, 253);

    private final transient NetworkClient networkClient;
    private final String host;
    private final int port;
    private final String currentUser;
    private final transient Map<String, PendingOperation> pendingOperations =
            new LinkedHashMap<String, PendingOperation>();
    private final transient List<Task> currentTasks = new ArrayList<Task>();

    private final DefaultTableModel model;
    private final JTable table;
    private final transient TableRowSorter<DefaultTableModel> sorter;
    private final JTextField searchField = new JTextField(15);
    private final JComboBox<String> scopeBox =
            new JComboBox<String>(new String[] {"全部任務", "我的任務"});
    private final JComboBox<String> statusBox =
            new JComboBox<String>(new String[] {"全部狀態", "未開始", "進行中", "已完成"});
    private final JLabel totalLabel = new JLabel();
    private final JLabel todoLabel = new JLabel();
    private final JLabel progressLabel = new JLabel();
    private final JLabel doneLabel = new JLabel();
    private final JLabel connectionLabel = new JLabel();
    private final JLabel percentLabel = new JLabel("0%");
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JButton addButton = new JButton("新增任務");
    private final JButton editButton = new JButton("編輯任務");
    private final JButton deleteButton = new JButton("刪除任務");
    private final JButton refreshButton = new JButton("重新整理");
    private final JButton reconnectButton = new JButton("重新連線");
    private final JButton logoutButton = new JButton("登出");

    private final CardLayout taskCardLayout = new CardLayout();
    private final JPanel taskCardPanel = new JPanel(taskCardLayout);
    private final CardLayout detailCardLayout = new CardLayout();
    private final JPanel detailCards = new JPanel(detailCardLayout);
    private final JPanel detailPanel = new JPanel(new BorderLayout(0, 7));
    private final JLabel detailName = new JLabel();
    private final JLabel detailOwner = new JLabel();
    private final JLabel detailDate = new JLabel();
    private final JLabel detailStatus = new JLabel();
    private final JLabel detailId = new JLabel();
    private final JLabel detailVersion = new JLabel();
    private final JLabel detailCreated = new JLabel();
    private final JLabel detailUpdated = new JLabel();
    private final JTextArea detailDescription = new JTextArea();

    private boolean connected;
    private boolean reconnecting;
    private boolean leavingWindow;

    /**
     * 建立正式主畫面。
     *
     * @param client 登入畫面已連線的同一個 NetworkClient
     * @param host 連線主機
     * @param port 連線 Port
     * @param username 目前登入名稱
     * @param initialTasks 登入初始同步所得清單
     */
    public MainFrame(
            NetworkClient client, String host, int port, String username, List<Task> initialTasks) {
        networkClient = client;
        this.host = host;
        this.port = port;
        currentUser = username;
        connected = client.isConnected();

        setTitle("多人協作待辦事項管理系統 - 任務清單");
        setSize(1080, 780);
        setMinimumSize(new Dimension(880, 650));
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(0, 10));
        getContentPane().setBackground(Color.WHITE);

        add(createTopPanel(), BorderLayout.NORTH);

        model = new DefaultTableModel(
                new String[] {"編號", "任務名稱", "負責人", "截止日期", "狀態"}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        table.setRowHeight(29);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setGridColor(new Color(232, 238, 245));
        table.setSelectionBackground(new Color(220, 236, 250));
        table.setSelectionForeground(Color.BLACK);
        table.getTableHeader().setBackground(new Color(227, 237, 248));
        table.getTableHeader().setFont(new Font("Dialog", Font.BOLD, 13));
        sorter = new TableRowSorter<DefaultTableModel>(model);
        table.setRowSorter(sorter);

        taskCardPanel.add(new JScrollPane(table), "TABLE");
        taskCardPanel.add(new JLabel("目前沒有任務", JLabel.CENTER), "EMPTY");
        taskCardPanel.add(new JLabel("找不到符合條件的任務", JLabel.CENTER), "NO_RESULT");

        JPanel mainPanel = new JPanel(new BorderLayout(0, 10));
        mainPanel.setBackground(Color.WHITE);
        mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 20));
        mainPanel.add(taskCardPanel, BorderLayout.CENTER);
        mainPanel.add(createDetailPanel(), BorderLayout.SOUTH);
        add(mainPanel, BorderLayout.CENTER);
        add(createButtonPanel(), BorderLayout.SOUTH);

        installListeners();
        // 【設計模式二：Observer Pattern】【Concrete Observer】【Register】
        networkClient.addListener(this);
        replaceTasks(initialTasks);
        updateConnectionDisplay();
        updateActionButtons();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                shutdownAndClose();
            }
        });
    }

    private JPanel createTopPanel() {
        JLabel title = new JLabel("任務清單");
        title.setFont(new Font("Dialog", Font.BOLD, 24));
        title.setForeground(DARK);
        JLabel userLabel = new JLabel("使用者：" + currentUser);
        userLabel.setForeground(DARK);
        userLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);
        connectionLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);

        JPanel identity = new JPanel();
        identity.setBackground(Color.WHITE);
        identity.setLayout(new BoxLayout(identity, BoxLayout.Y_AXIS));
        identity.add(userLabel);
        identity.add(Box.createVerticalStrut(5));
        identity.add(connectionLabel);

        JPanel heading = new JPanel(new BorderLayout());
        heading.setBackground(Color.WHITE);
        heading.setBorder(BorderFactory.createEmptyBorder(14, 20, 2, 20));
        heading.add(title, BorderLayout.WEST);
        heading.add(identity, BorderLayout.EAST);

        progressBar.setStringPainted(false);
        progressBar.setForeground(BLUE);
        progressBar.setPreferredSize(new Dimension(135, 11));
        JPanel stats = new JPanel(new FlowLayout(FlowLayout.LEFT, 22, 8));
        stats.setBackground(LIGHT);
        stats.setBorder(BorderFactory.createEmptyBorder(3, 13, 3, 13));
        stats.add(totalLabel);
        stats.add(todoLabel);
        stats.add(progressLabel);
        stats.add(doneLabel);

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 9));
        filters.setBackground(Color.WHITE);
        filters.add(new JLabel("搜尋："));
        filters.add(searchField);
        filters.add(new JLabel("範圍："));
        filters.add(scopeBox);
        filters.add(new JLabel("狀態："));
        filters.add(statusBox);

        percentLabel.setForeground(DARK);
        JPanel completion = new JPanel(new FlowLayout(FlowLayout.RIGHT, 7, 11));
        completion.setBackground(Color.WHITE);
        completion.add(new JLabel("完成率"));
        completion.add(progressBar);
        completion.add(percentLabel);
        JPanel searchRow = new JPanel(new BorderLayout());
        searchRow.setBackground(Color.WHITE);
        searchRow.add(filters, BorderLayout.WEST);
        searchRow.add(completion, BorderLayout.EAST);

        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(Color.WHITE);
        top.add(heading, BorderLayout.NORTH);
        top.add(stats, BorderLayout.CENTER);
        top.add(searchRow, BorderLayout.SOUTH);
        return top;
    }

    private JPanel createDetailPanel() {
        detailName.setFont(new Font("Dialog", Font.BOLD, 18));
        detailName.setForeground(DARK);
        JPanel basicInfo = new JPanel(new GridLayout(1, 3, 14, 0));
        basicInfo.setBackground(LIGHT);
        basicInfo.add(detailField("負責人", detailOwner));
        basicInfo.add(detailField("截止日期", detailDate));
        basicInfo.add(detailField("任務狀態", detailStatus));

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
        descriptionPanel.setBackground(LIGHT);
        JLabel descriptionTitle = new JLabel("任務說明");
        descriptionTitle.setForeground(DARK);
        descriptionTitle.setFont(new Font("Dialog", Font.BOLD, 13));
        descriptionPanel.add(descriptionTitle, BorderLayout.NORTH);
        descriptionPanel.add(descriptionScroll, BorderLayout.CENTER);

        JPanel metaInfo = new JPanel(new GridLayout(2, 2, 14, 6));
        metaInfo.setBackground(LIGHT);
        metaInfo.add(detailField("任務 ID", detailId));
        metaInfo.add(detailField("版本", detailVersion));
        metaInfo.add(detailField("建立資訊", detailCreated));
        metaInfo.add(detailField("最後修改", detailUpdated));

        JPanel detailContent = new JPanel(new BorderLayout(0, 10));
        detailContent.setBackground(LIGHT);
        detailContent.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        detailContent.add(detailName, BorderLayout.NORTH);
        JPanel center = new JPanel(new BorderLayout(0, 10));
        center.setBackground(LIGHT);
        center.add(basicInfo, BorderLayout.NORTH);
        center.add(descriptionPanel, BorderLayout.CENTER);
        detailContent.add(center, BorderLayout.CENTER);
        detailContent.add(metaInfo, BorderLayout.SOUTH);

        JLabel hint = new JLabel("請先選擇一筆任務，以查看詳細內容。", JLabel.CENTER);
        hint.setOpaque(true);
        hint.setBackground(LIGHT);
        hint.setForeground(new Color(112, 126, 141));
        detailCards.add(hint, "HINT");
        detailCards.add(detailContent, "DETAIL");
        detailPanel.setBackground(Color.WHITE);
        detailPanel.setPreferredSize(new Dimension(0, 75));
        JLabel detailTitle = new JLabel("任務內容");
        detailTitle.setFont(new Font("Dialog", Font.BOLD, 16));
        detailTitle.setForeground(DARK);
        detailPanel.add(detailTitle, BorderLayout.NORTH);
        detailPanel.add(detailCards, BorderLayout.CENTER);
        return detailPanel;
    }

    private JPanel createButtonPanel() {
        addButton.setOpaque(true);
        addButton.setBackground(BLUE);
        addButton.setForeground(Color.WHITE);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 9));
        buttons.setBackground(LIGHT);
        buttons.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 18));
        buttons.add(reconnectButton);
        buttons.add(refreshButton);
        buttons.add(logoutButton);
        buttons.add(addButton);
        buttons.add(editButton);
        buttons.add(deleteButton);
        return buttons;
    }

    private void installListeners() {
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showSelectedTask();
                updateActionButtons();
            }
        });
        addButton.addActionListener(event -> addTask());
        editButton.addActionListener(event -> editTask());
        deleteButton.addActionListener(event -> deleteTask());
        refreshButton.addActionListener(event -> requestRefresh());
        reconnectButton.addActionListener(event -> reconnect());
        logoutButton.addActionListener(event -> logoutToLogin());

        DocumentListener filterListener = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent event) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent event) { applyFilter(); }
        };
        searchField.getDocument().addDocumentListener(filterListener);
        scopeBox.addActionListener(event -> applyFilter());
        statusBox.addActionListener(event -> applyFilter());
    }

    private void addTask() {
        TaskDialog dialog = new TaskDialog(this);
        dialog.setVisible(true);
        Task draft = dialog.getTask();
        if (draft != null) {
            submitOperation(PendingOperation.ADD, () -> networkClient.addTask(draft));
        }
    }

    private void editTask() {
        Task selected = getSelectedTask(true);
        if (selected == null) {
            return;
        }
        TaskDialog dialog = new TaskDialog(this, selected);
        dialog.setVisible(true);
        Task edited = dialog.getTask();
        if (edited != null) {
            submitOperation(PendingOperation.UPDATE, () -> networkClient.updateTask(edited));
        }
    }

    private void deleteTask() {
        Task selected = getSelectedTask(true);
        if (selected == null) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(
                this, "確定要刪除「" + selected.getTitle() + "」嗎？",
                "刪除確認", JOptionPane.YES_NO_OPTION);
        if (answer == JOptionPane.YES_OPTION) {
            submitOperation(PendingOperation.DELETE,
                    () -> networkClient.deleteTask(selected.getId(), selected.getVersion()));
        }
    }

    private void requestRefresh() {
        submitOperation(PendingOperation.REFRESH, networkClient::requestTasks);
    }

    private void submitOperation(PendingOperation operation, RequestSupplier supplier) {
        try {
            String requestId = supplier.submit();
            pendingOperations.put(requestId, operation);
            updateActionButtons();
            connectionLabel.setText(operation.progressText);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            showError(exception.getMessage());
            updateActionButtons();
        }
    }

    private void reconnect() {
        if (connected || reconnecting) {
            return;
        }
        reconnecting = true;
        updateActionButtons();
        connectionLabel.setText("連線：重新連線中……");
        try {
            networkClient.connect(host, port, currentUser);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            reconnecting = false;
            updateConnectionDisplay();
            updateActionButtons();
            showError(exception.getMessage());
        }
    }

    private void logoutToLogin() {
        leavingWindow = true;
        // 【設計模式二：Observer Pattern】【Unregister】主畫面離開前解除註冊。
        networkClient.removeListener(this);
        networkClient.disconnect();
        LoginFrame login = new LoginFrame(networkClient, host, port, currentUser);
        login.setVisible(true);
        dispose();
    }

    private void shutdownAndClose() {
        leavingWindow = true;
        networkClient.removeListener(this);
        networkClient.disconnect();
        dispose();
    }

    private Task getSelectedTask(boolean warn) {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            if (warn) {
                JOptionPane.showMessageDialog(this, "請先選擇一筆任務！");
            }
            return null;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        if (modelRow < 0 || modelRow >= currentTasks.size()) {
            return null;
        }
        return currentTasks.get(modelRow);
    }

    private void replaceTasks(List<Task> tasks) {
        currentTasks.clear();
        currentTasks.addAll(tasks);
        table.clearSelection();
        model.setRowCount(0);
        for (int index = 0; index < currentTasks.size(); index++) {
            Task task = currentTasks.get(index);
            model.addRow(new Object[] {
                Integer.valueOf(index + 1), task.getTitle(), task.getAssignee(),
                task.getDueDate(), task.getStatus().getDisplayName()
            });
        }
        updateStatistics();
        applyFilter();
        showSelectedTask();
    }

    private void applyFilter() {
        final String keyword = searchField.getText().trim().toLowerCase(Locale.ROOT);
        final boolean mineOnly = "我的任務".equals(scopeBox.getSelectedItem());
        final String selectedStatus = (String) statusBox.getSelectedItem();
        sorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                int index = entry.getIdentifier().intValue();
                if (index < 0 || index >= currentTasks.size()) {
                    return false;
                }
                Task task = currentTasks.get(index);
                String searchable = (task.getTitle() + " " + task.getDescription() + " "
                        + task.getAssignee()).toLowerCase(Locale.ROOT);
                boolean keywordMatch = searchable.contains(keyword);
                boolean ownerMatch = !mineOnly
                        || task.getAssignee().equalsIgnoreCase(currentUser);
                boolean statusMatch = "全部狀態".equals(selectedStatus)
                        || task.getStatus().getDisplayName().equals(selectedStatus);
                return keywordMatch && ownerMatch && statusMatch;
            }
        });
        updateEmptyView();
        showSelectedTask();
    }

    private void updateStatistics() {
        int todo = 0;
        int progress = 0;
        int done = 0;
        for (Task task : currentTasks) {
            switch (task.getStatus()) {
                case TODO: todo++; break;
                case IN_PROGRESS: progress++; break;
                case DONE: done++; break;
                default: throw new IllegalStateException("未知任務狀態");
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

    private JPanel detailField(String heading, JLabel value) {
        JPanel field = new JPanel(new BorderLayout(0, 3));
        field.setBackground(LIGHT);
        JLabel label = new JLabel(heading);
        label.setFont(new Font("Dialog", Font.PLAIN, 12));
        label.setForeground(new Color(112, 126, 141));
        value.setFont(new Font("Dialog", Font.PLAIN, 14));
        value.setForeground(DARK);
        field.add(label, BorderLayout.NORTH);
        field.add(value, BorderLayout.CENTER);
        return field;
    }

    private void showSelectedTask() {
        Task task = getSelectedTask(false);
        if (task == null) {
            detailCardLayout.show(detailCards, "HINT");
            detailPanel.setPreferredSize(new Dimension(0, 75));
            detailPanel.revalidate();
            return;
        }
        detailCardLayout.show(detailCards, "DETAIL");
        detailPanel.setPreferredSize(new Dimension(0, 300));
        detailPanel.revalidate();
        detailName.setText(task.getTitle());
        detailOwner.setText(task.getAssignee());
        detailDate.setText(task.getDueDate().toString());
        detailStatus.setText(task.getStatus().getDisplayName());
        detailDescription.setText(
                task.getDescription().isEmpty() ? "（沒有填寫任務說明）" : task.getDescription());
        detailDescription.setCaretPosition(0);
        detailId.setText(task.getId());
        detailVersion.setText(String.valueOf(task.getVersion()));
        detailCreated.setText(task.getCreatedBy() + " / "
                + task.getCreatedAt().toString().replace('T', ' '));
        detailUpdated.setText(task.getUpdatedBy() + " / "
                + task.getUpdatedAt().toString().replace('T', ' '));
    }

    private void updateEmptyView() {
        if (currentTasks.isEmpty()) {
            taskCardLayout.show(taskCardPanel, "EMPTY");
        } else if (table.getRowCount() == 0) {
            taskCardLayout.show(taskCardPanel, "NO_RESULT");
        } else {
            taskCardLayout.show(taskCardPanel, "TABLE");
        }
    }

    private void updateConnectionDisplay() {
        if (connected) {
            connectionLabel.setText("連線：已連線");
            connectionLabel.setForeground(new Color(24, 128, 75));
        } else {
            connectionLabel.setText("連線：已斷線（清單可能已過期）");
            connectionLabel.setForeground(new Color(149, 91, 38));
        }
    }

    private void updateActionButtons() {
        boolean mutationPending = pendingOperations.containsValue(PendingOperation.ADD)
                || pendingOperations.containsValue(PendingOperation.UPDATE)
                || pendingOperations.containsValue(PendingOperation.DELETE);
        boolean canMutate = connected && !mutationPending;
        addButton.setEnabled(canMutate);
        editButton.setEnabled(canMutate && table.getSelectedRow() >= 0);
        deleteButton.setEnabled(canMutate && table.getSelectedRow() >= 0);
        refreshButton.setEnabled(connected && !pendingOperations.containsValue(PendingOperation.REFRESH));
        reconnectButton.setVisible(!connected);
        reconnectButton.setEnabled(!connected && !reconnecting);
        logoutButton.setEnabled(true);
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(
                this, message, "操作失敗", JOptionPane.ERROR_MESSAGE);
    }

    @Override
    public void onTasksUpdated(List<Task> tasks) {
        replaceTasks(tasks);
    }

    @Override
    public void onConnectionChanged(boolean value) {
        connected = value;
        reconnecting = false;
        if (!value) {
            pendingOperations.clear();
        }
        updateConnectionDisplay();
        updateActionButtons();
    }

    @Override
    public void onCommandResult(Message message) {
        PendingOperation operation = message.getRequestId() == null
                ? null : pendingOperations.remove(message.getRequestId());
        switch (message.getType()) {
            case SUCCESS:
                if (operation != null && operation != PendingOperation.REFRESH) {
                    JOptionPane.showMessageDialog(
                            this, message.getMessage(), "操作成功", JOptionPane.INFORMATION_MESSAGE);
                }
                break;
            case ERROR:
                showError(message.getMessage());
                break;
            case VERSION_CONFLICT:
                showError(message.getMessage()
                        + "\n已重新取得最新清單，請確認後再決定是否重新操作。");
                if (connected) {
                    requestRefresh();
                }
                break;
            case TASK_LIST:
                connectionLabel.setText("連線：清單已更新");
                break;
            case LOGIN_SUCCESS:
            case TASK_UPDATED:
                break;
            default:
                throw new IllegalStateException("未知訊息類型");
        }
        if (connected && message.getType() != Message.Type.TASK_LIST) {
            updateConnectionDisplay();
        }
        updateActionButtons();
    }

    @Override
    public void onError(String message) {
        String requestId = extractRequestId(message);
        if (requestId != null) {
            pendingOperations.remove(requestId);
        }
        updateActionButtons();
        if (!leavingWindow) {
            showError(message);
        }
    }

    private static String extractRequestId(String message) {
        String marker = "[requestId=";
        int start = message.indexOf(marker);
        if (start < 0) {
            return null;
        }
        start += marker.length();
        int end = message.indexOf(']', start);
        return end < 0 ? null : message.substring(start, end);
    }

    private enum PendingOperation {
        ADD("連線：等待新增結果……"),
        UPDATE("連線：等待修改結果……"),
        DELETE("連線：等待刪除結果……"),
        REFRESH("連線：重新整理中……");

        private final String progressText;

        PendingOperation(String progressText) {
            this.progressText = progressText;
        }
    }

    @FunctionalInterface
    private interface RequestSupplier {
        String submit();
    }
}
