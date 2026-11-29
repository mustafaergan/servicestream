package com.optona.servicestream.eclipse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** The exchanges captured in this workbench, newest first. Kept in memory only. */
final class ExchangeStore {
    private static final int MAX_PER_DIRECTION = 1000;
    private static final String FORMAT = "servicestream"; // export files are shared with the IntelliJ and VS Code versions

    interface Listener {
        /** Called on the thread that changed the store; {@code exchange == null} means the whole list changed. */
        void changed(String direction, Exchange exchange);
    }

    private final List<Exchange> incoming = new ArrayList<>();
    private final List<Exchange> outgoing = new ArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    volatile boolean listening = true;

    /**
     * Adds a new exchange, or replaces the one with the same id (a pending exchange that completed). While
     * listening is stopped new exchanges are dropped; rows already listed still get their completion.
     */
    void upsert(Exchange exchange) {
        List<Exchange> list = list(exchange.dir);
        synchronized (this) {
            int at = -1;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id.equals(exchange.id)) {
                    at = i;
                    break;
                }
            }
            if (at >= 0) {
                list.set(at, exchange);
            } else if (!listening) {
                return;
            } else {
                list.add(0, exchange);
                if (list.size() > MAX_PER_DIRECTION) list.remove(list.size() - 1);
            }
        }
        for (Listener l : listeners) l.changed(exchange.dir, exchange);
    }

    synchronized List<Exchange> snapshot(String direction) {
        return new ArrayList<>(list(direction));
    }

    void clear(String direction) {
        synchronized (this) {
            list(direction).clear();
        }
        for (Listener l : listeners) l.changed(direction, null);
    }

    void addListener(Listener listener) {
        listeners.add(listener);
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    static void exportTo(Path file, List<Exchange> exchanges) throws IOException {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("format", FORMAT);
        content.put("version", new MiniJson.Num("1"));
        content.put("exported", Instant.now().toString());
        List<Object> list = new ArrayList<>();
        for (Exchange exchange : exchanges) list.add(exchange.json);
        content.put("exchanges", list);
        Files.write(file, MiniJson.write(content, true).getBytes(StandardCharsets.UTF_8));
    }

    /** Adds the exchanges of an export file, whether listening is on or not; returns how many were added. */
    int importFrom(Path file) throws IOException {
        List<Exchange> valid = new ArrayList<>();
        try {
            Object content = MiniJson.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            if (!(content instanceof Map) || !FORMAT.equals(((Map<?, ?>) content).get("format"))
                    || !(((Map<?, ?>) content).get("exchanges") instanceof List)) {
                throw new IOException("Not a Service Stream export file");
            }
            for (Object item : (List<?>) ((Map<?, ?>) content).get("exchanges")) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> json = (Map<String, Object>) item;
                json.put("id", "imported-" + UUID.randomUUID()); // a file can be imported twice
                json.put("done", Boolean.TRUE);
                Exchange exchange = new Exchange(json);
                if (exchange.isValid()) valid.add(exchange);
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Not a Service Stream export file", e);
        }
        synchronized (this) {
            for (int i = valid.size() - 1; i >= 0; i--) { // the file is newest first, like the list
                List<Exchange> list = list(valid.get(i).dir);
                list.add(0, valid.get(i));
                if (list.size() > MAX_PER_DIRECTION) list.remove(list.size() - 1);
            }
        }
        if (!valid.isEmpty()) {
            for (Listener l : listeners) {
                l.changed(Exchange.IN, null);
                l.changed(Exchange.OUT, null);
            }
        }
        return valid.size();
    }

    private List<Exchange> list(String direction) {
        return Exchange.OUT.equals(direction) ? outgoing : incoming;
    }
}
