package com.optona.servicestream;

import javax.swing.table.AbstractTableModel;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Rows of one direction, newest first, narrowed by the filter text. */
final class ExchangeTableModel extends AbstractTableModel {
    static final int STATUS_COLUMN = 2;
    private static final String[] COLUMNS = {"Time", "Method", "Status", "URL", "Duration", "Size", "Via"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final boolean incoming;
    private List<Exchange> all = new ArrayList<>();
    private List<Exchange> rows = new ArrayList<>();
    private String filter = "";

    ExchangeTableModel(boolean incoming) {
        this.incoming = incoming;
    }

    void setAll(List<Exchange> exchanges) {
        all = new ArrayList<>(exchanges);
        refilter();
    }

    void upsert(Exchange exchange) {
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(exchange.id)) {
                all.set(i, exchange);
                int row = indexOf(exchange.id);
                if (row >= 0 && matches(exchange)) {
                    rows.set(row, exchange);
                    fireTableRowsUpdated(row, row);
                } else {
                    refilter();
                }
                return;
            }
        }
        all.add(0, exchange);
        if (matches(exchange)) {
            rows.add(0, exchange);
            fireTableRowsInserted(0, 0);
        }
    }

    void setFilter(String text) {
        filter = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        refilter();
    }

    Exchange get(int row) {
        return row >= 0 && row < rows.size() ? rows.get(row) : null;
    }

    int indexOf(String id) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private void refilter() {
        List<Exchange> visible = new ArrayList<>();
        for (Exchange e : all) {
            if (matches(e)) visible.add(e);
        }
        rows = visible;
        fireTableDataChanged();
    }

    private boolean matches(Exchange e) {
        if (filter.isEmpty()) return true;
        String text = (e.method + " " + e.url + " " + e.status + " " + e.client).toLowerCase(Locale.ROOT);
        for (String word : filter.split("\\s+")) {
            if (!text.contains(word)) return false;
        }
        return true;
    }

    @Override
    public int getRowCount() {
        return rows.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Object getValueAt(int row, int column) {
        Exchange e = rows.get(row);
        switch (column) {
            case 0: return TIME.format(Instant.ofEpochMilli(e.t));
            case 1: return e.method;
            case 2: return e.err != null && e.status == 0 ? "failed" : e.status == 0 ? "…" : String.valueOf(e.status);
            case 3: return incoming ? e.path() : e.url;
            case 4: return e.done ? e.dur + " ms" : "…";
            case 5: return Bodies.size(e.resSize);
            default: return incoming ? e.remote : e.client;
        }
    }

    /** For the status colour: 0 neutral, 1 success, 2 client or server error. */
    int severity(int row) {
        Exchange e = rows.get(row);
        if (e.status >= 400 || (e.err != null && e.status == 0)) return 2;
        return e.status >= 200 ? 1 : 0;
    }
}
