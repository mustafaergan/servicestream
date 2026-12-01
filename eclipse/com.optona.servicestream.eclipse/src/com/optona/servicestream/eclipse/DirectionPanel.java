package com.optona.servicestream.eclipse;

import java.io.IOException;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;

/**
 * One tab of the view: the captured exchanges of a direction on the left; on the right the request, which can be
 * edited and sent again, the captured response, and the response of the last send.
 */
final class DirectionPanel implements ExchangeStore.Listener {
    private static final String[] METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"};
    private static final String[] COLUMNS = {"Time", "Method", "Status", "URL", "Duration", "Size", "Via"};
    private static final int[] WIDTHS = {72, 64, 56, 380, 76, 70, 130};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final ServiceStreamView view;
    private final String direction;
    private final ExchangeStore store;
    private final Composite root;
    private final Table table;
    private final Text filter;
    private final ToolItem listenItem;
    private final ToolItem sendItem;
    private final ToolItem curlItem;
    private final ToolItem exportItem;
    private final CTabFolder detail;
    private final Combo method;
    private final Text url;
    private final Button sendButton;
    private final Text requestHeaders;
    private final Text requestBody;
    private final ResponsePane captured;
    private final ResponsePane sent;

    private List<Exchange> rows = new ArrayList<>();
    private Exchange shown;
    private String loadedBodyText = "";
    private boolean sending;
    private boolean refreshQueued;

    DirectionPanel(ServiceStreamView view, Composite parent, String direction) {
        this.view = view;
        this.direction = direction;
        this.store = Activator.store();

        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));
        SashForm sash = new SashForm(root, SWT.HORIZONTAL);
        sash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        // ---- left: toolbar, filter, table ----
        Composite left = new Composite(sash, SWT.NONE);
        GridLayout leftLayout = new GridLayout(2, false);
        leftLayout.marginWidth = 0;
        leftLayout.marginHeight = 0;
        left.setLayout(leftLayout);

        ToolBar bar = new ToolBar(left, SWT.FLAT | SWT.RIGHT);
        listenItem = item(bar, "", "", () -> view.toggleListening());
        new ToolItem(bar, SWT.SEPARATOR);
        sendItem = item(bar, "▶ Send", "Send the request shown in the Request tab again", this::send);
        curlItem = item(bar, "cURL", "Copy the request shown in the Request tab as a cURL command", this::copyCurl);
        item(bar, "Clear", "Remove all rows of this tab", () -> store.clear(direction));
        new ToolItem(bar, SWT.SEPARATOR);
        exportItem = item(bar, "Export...", "Save the selected rows (all rows when none is selected) to a file to share", this::exportRows);
        item(bar, "Import...", "Add the requests of an exported file to the lists", this::importRows);

        filter = new Text(left, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL);
        filter.setMessage("Filter by method, URL or status");
        filter.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filter.addModifyListener(e -> refresh());

        table = new Table(left, SWT.MULTI | SWT.FULL_SELECTION | SWT.BORDER | SWT.VIRTUAL);
        table.setHeaderVisible(true);
        table.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 2, 1));
        for (int i = 0; i < COLUMNS.length; i++) {
            TableColumn column = new TableColumn(table, SWT.LEFT);
            column.setText(COLUMNS[i]);
            column.setWidth(WIDTHS[i]);
        }
        table.addListener(SWT.SetData, e -> fill((TableItem) e.item, e.index));
        table.addListener(SWT.Selection, e -> selectionChanged());
        table.addListener(SWT.DefaultSelection, e -> send()); // double-click or Enter

        // ---- right: request, response, sent again ----
        detail = new CTabFolder(sash, SWT.BORDER | SWT.FLAT);
        Composite request = new Composite(detail, SWT.NONE);
        request.setLayout(new GridLayout(3, false));
        method = new Combo(request, SWT.DROP_DOWN);
        method.setItems(METHODS);
        method.setText("GET");
        url = new Text(request, SWT.BORDER | SWT.SINGLE);
        url.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        url.addModifyListener(e -> updateButtons());
        sendButton = new Button(request, SWT.PUSH);
        sendButton.setText("Send");
        sendButton.addListener(SWT.Selection, e -> send());
        SashForm parts = new SashForm(request, SWT.VERTICAL);
        parts.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1));
        requestHeaders = area(titled(parts, "Headers (Name: value, one per line)"), true);
        requestBody = area(titled(parts, "Body"), true);
        parts.setWeights(35, 65);
        tab("Request", request);

        captured = new ResponsePane(detail);
        tab("Response", captured.root);
        sent = new ResponsePane(detail);
        tab("Sent Again", sent.root);
        sent.message("Select a request and press ▶ to send it again. The response appears here.");
        detail.setSelection(0);
        sash.setWeights(50, 50);

        store.addListener(this);
        root.addDisposeListener(e -> store.removeListener(this));
        refresh();
    }

    Composite control() {
        return root;
    }

    // ---- widgets ----

    private static ToolItem item(ToolBar bar, String text, String tooltip, Runnable action) {
        ToolItem item = new ToolItem(bar, SWT.PUSH);
        item.setText(text);
        item.setToolTipText(tooltip);
        item.addListener(SWT.Selection, e -> action.run());
        return item;
    }

    private void tab(String title, Composite content) {
        CTabItem item = new CTabItem(detail, SWT.NONE);
        item.setText(title);
        item.setControl(content);
    }

    static Composite titled(Composite parent, String title) {
        Composite box = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        box.setLayout(layout);
        new Label(box, SWT.NONE).setText(title);
        return box;
    }

    static Text area(Composite parent, boolean editable) {
        Text text = new Text(parent, SWT.MULTI | SWT.BORDER | SWT.H_SCROLL | SWT.V_SCROLL | (editable ? 0 : SWT.READ_ONLY));
        text.setFont(JFaceResources.getTextFont());
        text.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        return text;
    }

    // ---- list ----

    @Override
    public void changed(String changedDirection, Exchange exchange) {
        if (!direction.equals(changedDirection) || root.isDisposed()) return;
        synchronized (this) {
            if (refreshQueued) return; // many exchanges in a burst cause one refresh
            refreshQueued = true;
        }
        Display display = root.getDisplay();
        display.asyncExec(() -> {
            synchronized (this) {
                refreshQueued = false;
            }
            if (!root.isDisposed()) refresh();
        });
    }

    void refresh() {
        Set<String> selected = new HashSet<>();
        for (int index : table.getSelectionIndices()) {
            if (index < rows.size()) selected.add(rows.get(index).id);
        }
        String needle = filter.getText().trim().toLowerCase(Locale.ROOT);
        List<Exchange> next = new ArrayList<>();
        for (Exchange e : store.snapshot(direction)) {
            if (needle.isEmpty() || (e.method() + " " + e.url() + " " + statusText(e)).toLowerCase(Locale.ROOT).contains(needle)) {
                next.add(e);
            }
        }
        rows = next;
        table.setItemCount(rows.size());
        table.clearAll();
        List<Integer> indices = new ArrayList<>();
        Exchange current = null;
        for (int i = 0; i < rows.size(); i++) {
            if (selected.contains(rows.get(i).id)) indices.add(i);
            if (shown != null && shown.id.equals(rows.get(i).id)) current = rows.get(i);
        }
        table.setSelection(indices.stream().mapToInt(Integer::intValue).toArray());
        if (shown != null && current == null && store.snapshot(direction).stream().noneMatch(e -> e.id.equals(shown.id))) {
            show(null); // the row was cleared
        } else if (current != null && current != shown) {
            // A pending exchange that completed: refresh the response, leave the (possibly edited) request alone.
            shown = current;
            captured.show(current);
        }
        updateButtons();
    }

    private void fill(TableItem item, int index) {
        if (index >= rows.size()) return;
        Exchange e = rows.get(index);
        boolean finished = e.done() || e.error() != null;
        item.setText(new String[] {
                e.number("t") > 0 ? TIME.format(Instant.ofEpochMilli(e.number("t"))) : "",
                e.method(), statusText(e), Exchange.IN.equals(direction) ? e.path() : e.url(),
                finished ? e.number("dur") + " ms" : "", e.done() ? Bodies.size(e.number("resSize")) : "", e.via()});
        if (finished) {
            boolean failed = e.error() != null || e.status() >= 400;
            item.setForeground(2, item.getDisplay().getSystemColor(failed ? SWT.COLOR_RED : SWT.COLOR_DARK_GREEN));
        }
    }

    private static String statusText(Exchange e) {
        if (e.error() != null) return "ERR";
        if (!e.done()) return "…";
        return e.status() > 0 ? String.valueOf(e.status()) : "";
    }

    private void selectionChanged() {
        int index = table.getSelectionIndex();
        Exchange selected = index >= 0 && index < rows.size() ? rows.get(index) : null;
        if (selected == null || (shown != null && shown.id.equals(selected.id))) return;
        show(selected);
    }

    private void show(Exchange exchange) {
        shown = exchange;
        if (exchange == null) {
            method.setText("GET");
            url.setText("");
            requestHeaders.setText("");
            requestBody.setText("");
            loadedBodyText = "";
            captured.message("");
        } else {
            method.setText(exchange.method().isEmpty() ? "GET" : exchange.method());
            url.setText(exchange.url());
            requestHeaders.setText(Bodies.headers(exchange.requestHeaders()));
            String note = exchange.string("reqNote");
            loadedBodyText = exchange.requestBody().length == 0 && note != null
                    ? ""
                    : Bodies.text(exchange.requestBody(), Exchange.header(exchange.requestHeaders(), "Content-Type"), true);
            requestBody.setText(loadedBodyText);
            requestBody.setMessage(note == null ? "" : note);
            captured.show(exchange);
        }
        updateButtons();
    }

    void updateButtons() {
        boolean hasUrl = !url.getText().trim().isEmpty();
        sendItem.setEnabled(!sending && hasUrl);
        sendButton.setEnabled(!sending && hasUrl);
        curlItem.setEnabled(hasUrl);
        exportItem.setEnabled(!rows.isEmpty());
        listenItem.setText(store.listening ? "■ Stop" : "● Start");
        listenItem.setToolTipText(store.listening
                ? "Stop adding new requests to the lists"
                : "Start adding the requests of the running application to the lists");
        listenItem.getParent().getParent().layout();
    }

    // ---- actions ----

    private String methodText() {
        String value = method.getText().trim().toUpperCase(Locale.ROOT);
        return value.isEmpty() ? "GET" : value;
    }

    /** An edited body is typed as plain text; it is compressed again when the request still says it is gzip. */
    private static byte[] encoded(byte[] body, String contentEncoding) {
        boolean gzip = contentEncoding != null && contentEncoding.toLowerCase(Locale.ROOT).contains("gzip");
        return gzip && body.length > 0 ? Bodies.gzip(body) : body;
    }

    void send() {
        String target = url.getText().trim();
        if (sending || target.isEmpty()) return;
        String verb = methodText();
        List<List<String>> headers = Bodies.parseHeaders(requestHeaders.getText());
        if (Exchange.OUT.equals(direction) && Activator.preferences().getBoolean(Activator.PREF_CONFIRM_OUTGOING)
                && !verb.equals("GET") && !verb.equals("HEAD") && !verb.equals("OPTIONS")) {
            MessageDialog dialog = new MessageDialog(root.getShell(), "Send Outgoing Call Again", null,
                    "This sends a real " + verb + " request to\n" + target + "\n\nThe other system will process it again.",
                    MessageDialog.QUESTION, 0, "Send", "Cancel");
            if (dialog.open() != 0) return;
        }
        // An untouched body goes out byte for byte as captured; an edited one as the text in the editor.
        String text = requestBody.getText().replace("\r\n", "\n");
        byte[] body = shown != null && text.equals(loadedBodyText.replace("\r\n", "\n"))
                ? shown.requestBody()
                : encoded(text.getBytes(Exchange.charset(Exchange.header(Bodies.pairs(headers), "Content-Type"))),
                        Exchange.header(Bodies.pairs(headers), "Content-Encoding"));
        sending = true;
        sent.message("Sending " + verb + " " + target + " …");
        detail.setSelection(2);
        updateButtons();
        Display display = root.getDisplay();
        Thread worker = new Thread(() -> {
            RequestSender.Result result = RequestSender.send(verb, target, headers, body);
            display.asyncExec(() -> {
                sending = false;
                if (root.isDisposed()) return;
                sent.show(result);
                updateButtons();
            });
        }, "ServiceStream-send");
        worker.setDaemon(true);
        worker.start();
    }

    private void copyCurl() {
        Clipboard clipboard = new Clipboard(root.getDisplay());
        try {
            String command = Bodies.curl(methodText(), url.getText().trim(), Bodies.parseHeaders(requestHeaders.getText()),
                    requestBody.getText().replace("\r\n", "\n"));
            clipboard.setContents(new Object[] {command}, new Transfer[] {TextTransfer.getInstance()});
        } finally {
            clipboard.dispose();
        }
    }

    private void exportRows() {
        List<Exchange> selected = new ArrayList<>();
        for (int index : table.getSelectionIndices()) {
            if (index < rows.size()) selected.add(rows.get(index));
        }
        if (selected.isEmpty()) selected.addAll(rows);
        if (selected.isEmpty()) return;
        FileDialog dialog = new FileDialog(root.getShell(), SWT.SAVE);
        dialog.setText("Export " + selected.size() + (selected.size() == 1 ? " Request" : " Requests")
                + " (headers and bodies are saved as captured, tokens included)");
        dialog.setFilterExtensions(new String[] {"*.json"});
        dialog.setFilterPath(ResourcesPlugin.getWorkspace().getRoot().getLocation().toOSString());
        dialog.setFileName("service-stream-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".json");
        dialog.setOverwrite(true);
        String file = dialog.open();
        if (file == null) return;
        try {
            ExchangeStore.exportTo(Paths.get(file), selected);
        } catch (IOException e) {
            MessageDialog.openError(root.getShell(), "Export Requests", "Could not write " + file + ": " + e.getMessage());
        }
    }

    private void importRows() {
        FileDialog dialog = new FileDialog(root.getShell(), SWT.OPEN);
        dialog.setText("Import Requests");
        dialog.setFilterExtensions(new String[] {"*.json"});
        dialog.setFilterPath(ResourcesPlugin.getWorkspace().getRoot().getLocation().toOSString());
        String file = dialog.open();
        if (file == null) return;
        try {
            if (store.importFrom(Paths.get(file)) == 0) {
                MessageDialog.openInformation(root.getShell(), "Import Requests", "The file contains no requests.");
            }
        } catch (IOException | RuntimeException e) {
            MessageDialog.openError(root.getShell(), "Import Requests", "Could not read " + file + ": " + e.getMessage());
        }
    }

    // ---- hooks for the snapshot check ----

    boolean selectFirst() {
        if (rows.isEmpty()) return false;
        table.setSelection(0);
        selectionChanged();
        return true;
    }

    boolean isSending() {
        return sending;
    }

    int rowCount() {
        return rows.size();
    }

    /** What the widgets of this tab show right now, as text. */
    String describe() {
        StringBuilder out = new StringBuilder();
        out.append("toolbar: ").append(listenItem.getText()).append(" | send enabled=").append(sendItem.getEnabled()).append('\n');
        for (int i = 0; i < Math.min(table.getItemCount(), 8); i++) {
            TableItem item = table.getItem(i);
            out.append(table.isSelected(i) ? "> " : "  ");
            for (int c = 0; c < COLUMNS.length; c++) out.append(item.getText(c)).append(" | ");
            out.append('\n');
        }
        out.append("detail tab: ").append(detail.getSelection().getText()).append('\n');
        out.append("request: ").append(method.getText()).append(' ').append(url.getText()).append('\n');
        out.append("request headers:\n").append(requestHeaders.getText()).append('\n');
        out.append("request body:\n").append(requestBody.getText()).append('\n');
        out.append("response: ").append(captured.describe()).append('\n');
        out.append("sent again: ").append(sent.describe()).append('\n');
        return out.toString();
    }

    /** Status line, headers and body of a response; read-only. */
    static final class ResponsePane {
        final Composite root;
        private final Label status;
        private final Text headers;
        private final Text body;

        ResponsePane(Composite parent) {
            root = new Composite(parent, SWT.NONE);
            root.setLayout(new GridLayout(1, false));
            status = new Label(root, SWT.NONE);
            status.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            SashForm parts = new SashForm(root, SWT.VERTICAL);
            parts.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
            headers = area(titled(parts, "Headers"), false);
            body = area(titled(parts, "Body"), false);
            parts.setWeights(30, 70);
        }

        void message(String text) {
            set(text, false, "", "");
        }

        void show(Exchange e) {
            if (!e.done() && e.error() == null) {
                message("Waiting for the response…");
                return;
            }
            String line = e.error() != null
                    ? e.error() + "  ·  " + e.number("dur") + " ms"
                    : "HTTP " + e.status() + "  ·  " + e.number("dur") + " ms  ·  " + Bodies.size(e.number("resSize"));
            set(line, e.error() != null || e.status() >= 400, Bodies.headers(e.responseHeaders()),
                    content(e.responseBody(), Exchange.header(e.responseHeaders(), "Content-Type"), e.string("resNote")));
        }

        void show(RequestSender.Result r) {
            String line = r.error != null
                    ? r.error + "  ·  " + r.millis + " ms"
                    : "HTTP " + r.status + "  ·  " + r.millis + " ms  ·  " + Bodies.size(r.body.length);
            if (!r.skippedHeaders.isEmpty()) line += "  ·  not sent: " + String.join(", ", r.skippedHeaders);
            List<String[]> pairs = Bodies.pairs(r.headers);
            set(line, r.error != null || r.status >= 400, Bodies.headers(pairs),
                    content(r.body, Exchange.header(pairs, "Content-Type"), null));
        }

        String describe() {
            return status.getText() + "\n" + headers.getText() + "\n" + body.getText();
        }

        private static String content(byte[] bytes, String contentType, String note) {
            String text = Bodies.text(bytes, contentType, true);
            if (note == null) return text;
            return text.isEmpty() ? "(" + note + ")" : text + "\n\n(" + note + ")";
        }

        private void set(String line, boolean failed, String headerText, String bodyText) {
            status.setText(line);
            status.setForeground(failed ? status.getDisplay().getSystemColor(SWT.COLOR_RED) : null);
            headers.setText(headerText);
            body.setText(bodyText);
        }
    }
}
