package com.optona.servicestream;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The exchanges captured for one project, newest first. Kept in memory only. */
@Service(Service.Level.PROJECT)
public final class ExchangeStore {
    private static final int MAX_PER_DIRECTION = 1000;

    public interface Listener {
        /** Called on the thread that changed the store; {@code exchange == null} means the list was cleared. */
        void changed(String direction, Exchange exchange);
    }

    private final List<Exchange> incoming = new ArrayList<>();
    private final List<Exchange> outgoing = new ArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public static ExchangeStore getInstance(Project project) {
        return project.getService(ExchangeStore.class);
    }

    /**
     * Adds a new exchange, or replaces the one with the same id (a pending exchange that completed).
     * While listening is stopped new exchanges are dropped; rows already listed still get their completion.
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
            } else if (!ServiceStreamSettings.settings().listening) {
                return;
            } else {
                list.add(0, exchange);
                if (list.size() > MAX_PER_DIRECTION) list.remove(list.size() - 1);
            }
        }
        for (Listener l : listeners) l.changed(exchange.dir, exchange);
    }

    /** Adds exchanges read from an export file, whether listening is on or not. They get new ids: a file can be imported twice. */
    void addImported(List<Exchange> exchanges) {
        for (int i = exchanges.size() - 1; i >= 0; i--) { // the file is newest first, like the list
            Exchange exchange = exchanges.get(i);
            exchange.id = "imported-" + java.util.UUID.randomUUID();
            exchange.done = true;
            List<Exchange> list = list(exchange.dir);
            synchronized (this) {
                list.add(0, exchange);
                if (list.size() > MAX_PER_DIRECTION) list.remove(list.size() - 1);
            }
        }
        for (Listener l : listeners) {
            l.changed(Exchange.IN, null);
            l.changed(Exchange.OUT, null);
        }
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

    private List<Exchange> list(String direction) {
        return Exchange.OUT.equals(direction) ? outgoing : incoming;
    }
}
