package com.optona.servicestream;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One tab of the tool window: the captured exchanges of a direction on the left; on the right the request, which
 * can be edited and sent again, the captured response, and the response of the last send.
 */
final class ExchangePanel extends JPanel implements Disposable, ExchangeStore.Listener {
    private static final String[] METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"};

    private final Project project;
    private final String direction;
    private final ExchangeStore store;
    private final ExchangeTableModel model;
    private final JBTable table;

    private final ComboBox<String> methodBox = new ComboBox<>(METHODS);
    private final JBTextField urlField = new JBTextField();
    private final JBTextArea requestHeaders = area(true);
    private final JBTextArea requestBody = area(true);
    private final MessageView capturedResponse = new MessageView();
    private final MessageView sentResponse = new MessageView();
    private final JBTabbedPane tabs = new JBTabbedPane();

    /** The exchange loaded in the request editor, and the body text it was loaded with. */
    private Exchange shown;
    private String loadedBodyText = "";
    private boolean sending;

    ExchangePanel(Project project, String direction) {
        super(new BorderLayout());
        this.project = project;
        this.direction = direction;
        this.store = ExchangeStore.getInstance(project);
        this.model = new ExchangeTableModel(Exchange.IN.equals(direction));
        this.table = new JBTable(model);

        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION); // several rows can be exported together
        table.setShowGrid(false);
        updateEmptyText();
        int[] widths = {84, 72, 60, 420, 76, 72, 130};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(JBUI.scale(widths[i]));
            // Time, method and status stay readable in a narrow tool window; the URL gives way instead.
            if (i < 3) table.getColumnModel().getColumn(i).setMinWidth(JBUI.scale(widths[i]));
        }
        table.getColumnModel().getColumn(ExchangeTableModel.STATUS_COLUMN).setCellRenderer(new StatusRenderer());
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) selectionChanged();
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) send();
            }
        });

        SearchTextField filter = new SearchTextField(false);
        filter.getTextEditor().getEmptyText().setText("Filter by method, URL or status");
        filter.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                String id = shown == null ? null : shown.id;
                model.setFilter(filter.getText());
                reselect(id);
            }
        });

        ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("ServiceStream", actions(), true);
        toolbar.setTargetComponent(this);
        JPanel top = new JPanel(new BorderLayout());
        top.add(toolbar.getComponent(), BorderLayout.WEST);
        top.add(filter, BorderLayout.CENTER);

        JPanel left = new JPanel(new BorderLayout());
        left.add(top, BorderLayout.NORTH);
        left.add(new JBScrollPane(table), BorderLayout.CENTER);

        tabs.addTab("Request", requestEditor());
        tabs.addTab("Response", capturedResponse);
        tabs.addTab("Sent Again", sentResponse);
        sentResponse.message("Select a request and press ▶ to send it again. The response appears here.");

        JBSplitter splitter = new JBSplitter(false, 0.5f);
        splitter.setFirstComponent(left);
        splitter.setSecondComponent(tabs);
        add(splitter, BorderLayout.CENTER);

        model.setAll(store.snapshot(direction));
        store.addListener(this);
    }

    private JComponent requestEditor() {
        methodBox.setEditable(true);
        JButton sendButton = new JButton("Send", AllIcons.Actions.Execute);
        sendButton.addActionListener(e -> send());
        JPanel line = new JPanel(new BorderLayout(JBUI.scale(4), 0));
        line.setBorder(JBUI.Borders.empty(4));
        line.add(methodBox, BorderLayout.WEST);
        line.add(urlField, BorderLayout.CENTER);
        line.add(sendButton, BorderLayout.EAST);

        JBSplitter parts = new JBSplitter(true, 0.35f);
        parts.setFirstComponent(titled("Headers (Name: value, one per line)", requestHeaders));
        parts.setSecondComponent(titled("Body", requestBody));

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(line, BorderLayout.NORTH);
        panel.add(parts, BorderLayout.CENTER);
        return panel;
    }

    private void updateEmptyText() {
        String text;
        if (!ServiceStreamSettings.settings().listening) {
            text = "Listening is stopped. Press the red Start Listening button to list requests again.";
        } else if (Exchange.IN.equals(direction)) {
            text = "No incoming requests yet. Start the application with Run or Debug and call one of its services.";
        } else {
            text = "No outgoing calls yet. Start the application with Run or Debug; calls it makes to other services appear here.";
        }
        if (!text.equals(table.getEmptyText().getText())) table.getEmptyText().setText(text);
    }

    private DefaultActionGroup actions() {
        DefaultActionGroup group = new DefaultActionGroup();
        group.add(new DumbAwareAction() {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                ServiceStreamSettings.State settings = ServiceStreamSettings.settings();
                settings.listening = !settings.listening;
            }

            @Override
            public void update(@NotNull AnActionEvent e) {
                boolean listening = ServiceStreamSettings.settings().listening;
                e.getPresentation().setIcon(listening ? AllIcons.Actions.Suspend : AllIcons.Debugger.Db_set_breakpoint);
                e.getPresentation().setText(listening ? "Stop Listening" : "Start Listening");
                e.getPresentation().setDescription(listening
                        ? "Stop adding new requests to the lists"
                        : "Start adding the requests of the running application to the lists");
                updateEmptyText(); // the button is shared by both tabs
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
        group.addSeparator();
        group.add(new DumbAwareAction("Send Request Again", "Send the request shown in the Request tab", AllIcons.Actions.Execute) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                send();
            }

            @Override
            public void update(@NotNull AnActionEvent e) {
                e.getPresentation().setEnabled(!sending && !urlField.getText().isBlank());
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
        group.add(new DumbAwareAction("Copy as cURL", "Copy the request shown in the Request tab as a cURL command", AllIcons.Actions.Copy) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                CopyPasteManager.getInstance().setContents(new StringSelection(Bodies.curl(method(), urlField.getText().trim(),
                        Bodies.parseHeaders(requestHeaders.getText()), requestBody.getText())));
            }

            @Override
            public void update(@NotNull AnActionEvent e) {
                e.getPresentation().setEnabled(!urlField.getText().isBlank());
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
        group.add(new DumbAwareAction("Clear", "Remove all rows of this tab", AllIcons.Actions.GC) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                store.clear(direction);
            }
        });
        group.addSeparator();
        group.add(new DumbAwareAction("Export...", "Save the selected rows (all rows when none is selected) to a file to share", AllIcons.ToolbarDecorator.Export) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                exportRows();
            }

            @Override
            public void update(@NotNull AnActionEvent e) {
                e.getPresentation().setEnabled(table.getRowCount() > 0);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
        group.add(new DumbAwareAction("Import...", "Add the requests of an exported file to the lists", AllIcons.ToolbarDecorator.Import) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                importRows();
            }
        });
        group.addSeparator();
        DefaultActionGroup options = new DefaultActionGroup("Options", true);
        options.getTemplatePresentation().setIcon(AllIcons.General.GearPlain);
        options.add(new ToggleAction("Capture Applications Started with Run or Debug") {
            @Override
            public boolean isSelected(@NotNull AnActionEvent e) {
                return ServiceStreamSettings.settings().capture;
            }

            @Override
            public void setSelected(@NotNull AnActionEvent e, boolean state) {
                ServiceStreamSettings.settings().capture = state;
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.BGT;
            }
        });
        options.add(new ToggleAction("Ask Before Sending Outgoing Calls Again") {
            @Override
            public boolean isSelected(@NotNull AnActionEvent e) {
                return ServiceStreamSettings.settings().confirmOutgoing;
            }

            @Override
            public void setSelected(@NotNull AnActionEvent e, boolean state) {
                ServiceStreamSettings.settings().confirmOutgoing = state;
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.BGT;
            }
        });
        group.add(options);
        return group;
    }

    // ---- export and import ----

    private void exportRows() {
        List<Exchange> rows = new ArrayList<>();
        for (int row : table.getSelectedRows()) rows.add(model.get(row));
        if (rows.isEmpty()) {
            for (int row = 0; row < table.getRowCount(); row++) rows.add(model.get(row));
        }
        if (rows.isEmpty()) return;
        FileSaverDescriptor descriptor = new FileSaverDescriptor("Export " + rows.size() + (rows.size() == 1 ? " Request" : " Requests"),
                "Headers and bodies are saved as captured, including any tokens and passwords in them.", "json");
        String name = "service-stream-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".json";
        VirtualFileWrapper target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                .save(ProjectUtil.guessProjectDir(project), name);
        if (target == null) return;
        try {
            ExchangeFile.write(target.getFile().toPath(), rows);
        } catch (IOException e) {
            Messages.showErrorDialog(project, "Could not write " + target.getFile() + ": " + e.getMessage(), "Export Requests");
        }
    }

    private void importRows() {
        VirtualFile file = FileChooser.chooseFile(FileChooserDescriptorFactory.createSingleFileDescriptor("json").withTitle("Import Requests"), project,
                ProjectUtil.guessProjectDir(project));
        if (file == null) return;
        try {
            List<Exchange> imported = ExchangeFile.read(file.toNioPath());
            if (imported.isEmpty()) {
                Messages.showInfoMessage(project, "The file contains no requests.", "Import Requests");
                return;
            }
            store.addImported(imported);
        } catch (IOException | RuntimeException e) {
            Messages.showErrorDialog(project, "Could not read " + file.getPresentableUrl() + ": " + e.getMessage(), "Import Requests");
        }
    }

    // ---- store events ----

    @Override
    public void changed(String changedDirection, Exchange exchange) {
        if (!direction.equals(changedDirection)) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            String id = shown == null ? null : shown.id;
            List<String> selectedIds = new ArrayList<>();
            for (int row : table.getSelectedRows()) selectedIds.add(model.get(row).id);
            if (exchange == null) {
                model.setAll(store.snapshot(direction));
            } else {
                model.upsert(exchange);
            }
            if (selectedIds.size() > 1) {
                table.clearSelection();
                for (String selectedId : selectedIds) {
                    int row = model.indexOf(selectedId);
                    if (row >= 0) table.getSelectionModel().addSelectionInterval(row, row);
                }
            } else {
                reselect(id);
            }
            // A pending exchange that completed: refresh the response, leave the (possibly edited) request alone.
            if (exchange != null && exchange.id.equals(id)) {
                shown = exchange;
                capturedResponse.show(exchange);
            }
        }, ModalityState.any(), project.getDisposed());
    }

    private void reselect(String id) {
        int row = id == null ? -1 : model.indexOf(id);
        if (row >= 0) table.getSelectionModel().setSelectionInterval(row, row);
    }

    private void selectionChanged() {
        Exchange selected = model.get(table.getSelectedRow());
        if (selected == null || (shown != null && shown.id.equals(selected.id))) return;
        shown = selected;
        methodBox.setSelectedItem(selected.method);
        urlField.setText(selected.url);
        urlField.setCaretPosition(0);
        requestHeaders.setText(Bodies.headers(selected.requestHeaders()));
        requestHeaders.setCaretPosition(0);
        loadedBodyText = selected.requestBody().length == 0 && selected.reqNote != null
                ? ""
                : Bodies.text(selected.requestBody(), selected.requestContentType(), true);
        requestBody.setText(loadedBodyText);
        requestBody.setCaretPosition(0);
        requestBody.getEmptyText().setText(selected.reqNote == null ? "" : selected.reqNote);
        capturedResponse.show(selected);
    }

    // ---- sending ----

    private String method() {
        Object item = methodBox.getEditor().getItem();
        String method = item == null ? "" : item.toString().trim().toUpperCase(Locale.ROOT);
        return method.isEmpty() ? "GET" : method;
    }

    /** An edited body is typed as plain text; it is compressed again when the request still says it is gzip. */
    private static byte[] encoded(byte[] body, String contentEncoding) {
        boolean gzip = contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip");
        return gzip && body.length > 0 ? Bodies.gzip(body) : body;
    }

    private void send() {
        if (sending) return;
        String url = urlField.getText().trim();
        if (url.isEmpty()) return;
        String method = method();
        List<List<String>> headers = Bodies.parseHeaders(requestHeaders.getText());

        if (Exchange.OUT.equals(direction) && ServiceStreamSettings.settings().confirmOutgoing
                && !method.equals("GET") && !method.equals("HEAD") && !method.equals("OPTIONS")) {
            int answer = Messages.showYesNoDialog(project,
                    "This sends a real " + method + " request to\n" + url + "\n\nThe other system will process it again.",
                    "Send Outgoing Call Again", "Send", "Cancel", Messages.getQuestionIcon());
            if (answer != Messages.YES) return;
        }

        // An untouched body goes out byte for byte as captured; an edited one as the text in the editor.
        String text = requestBody.getText();
        byte[] body = shown != null && text.equals(loadedBodyText)
                ? shown.requestBody()
                : encoded(text.getBytes(Exchange.charset(Exchange.header(headers, "Content-Type"))),
                        Exchange.header(headers, "Content-Encoding"));

        sending = true;
        sentResponse.message("Sending " + method + " " + url + " …");
        tabs.setSelectedComponent(sentResponse);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            RequestSender.Result result = RequestSender.send(method, url, headers, body);
            ApplicationManager.getApplication().invokeLater(() -> {
                sending = false;
                sentResponse.show(result);
            }, ModalityState.any(), project.getDisposed());
        });
    }

    @Override
    public void dispose() {
        store.removeListener(this);
    }

    // ---- small pieces ----

    private static JBTextArea area(boolean editable) {
        JBTextArea area = new JBTextArea();
        area.setEditable(editable);
        Font font = EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN);
        area.setFont(font);
        area.setMargin(JBUI.insets(4));
        return area;
    }

    private static JComponent titled(String title, JComponent content) {
        JPanel panel = new JPanel(new BorderLayout());
        JBLabel label = new JBLabel(title);
        label.setBorder(JBUI.Borders.empty(2, 6));
        label.setFontColor(com.intellij.util.ui.UIUtil.FontColor.BRIGHTER);
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JBScrollPane(content), BorderLayout.CENTER);
        return panel;
    }

    /** Status line, headers and body of a response; read-only. */
    private static final class MessageView extends JPanel {
        private final JBLabel status = new JBLabel(" ");
        private final JBTextArea headers = area(false);
        private final JBTextArea body = area(false);

        MessageView() {
            super(new BorderLayout());
            status.setBorder(JBUI.Borders.empty(6));
            JBSplitter parts = new JBSplitter(true, 0.3f);
            parts.setFirstComponent(titled("Headers", headers));
            parts.setSecondComponent(titled("Body", body));
            add(status, BorderLayout.NORTH);
            add(parts, BorderLayout.CENTER);
        }

        void message(String text) {
            status.setForeground(JBColor.foreground());
            status.setText(text);
            headers.setText("");
            body.setText("");
        }

        void show(Exchange e) {
            boolean failed = e.err != null && e.status == 0;
            String line = failed ? "Failed: " + e.err
                    : (e.status == 0 ? "Waiting for the response" : "HTTP " + e.status)
                    + (e.done ? "  ·  " + e.dur + " ms" : "  ·  in progress")
                    + "  ·  " + Bodies.size(e.resSize)
                    + (e.err != null ? "  ·  " + e.err : "");
            set(line, failed || e.status >= 400, Bodies.headers(e.responseHeaders()),
                    content(e.responseBody(), e.responseContentType(), e.resSize, e.resNote));
        }

        void show(RequestSender.Result r) {
            String line = r.error != null ? "Failed: " + r.error + "  ·  " + r.millis + " ms"
                    : "HTTP " + r.status + "  ·  " + r.millis + " ms  ·  " + Bodies.size(r.body.length);
            if (!r.skippedHeaders.isEmpty()) line += "  ·  not sent: " + String.join(", ", r.skippedHeaders);
            set(line, r.error != null || r.status >= 400, Bodies.headers(r.headers),
                    content(r.body, Exchange.header(r.headers, "Content-Type"), r.body.length, null));
        }

        private static String content(byte[] bytes, String contentType, long total, String note) {
            if (bytes.length == 0 && note != null) return "(" + note + ")";
            String text = Bodies.text(bytes, contentType, true);
            if (total > bytes.length) {
                text += "\n\n(showing the first " + Bodies.size(bytes.length) + " of " + Bodies.size(total) + ")";
            }
            return text;
        }

        private void set(String line, boolean error, String headerText, String bodyText) {
            status.setForeground(error ? JBColor.RED : JBColor.foreground());
            status.setText(line);
            headers.setText(headerText);
            headers.setCaretPosition(0);
            body.setText(bodyText);
            body.setCaretPosition(0);
        }
    }

    private final class StatusRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, selected, focus, row, column);
            if (!selected) {
                int severity = model.severity(row);
                c.setForeground(severity == 2 ? JBColor.RED : severity == 1 ? new JBColor(0x2E7D32, 0x6BBF6B) : t.getForeground());
            }
            return c;
        }
    }
}
