package com.optona.servicestream.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Outgoing calls through {@code java.net.HttpURLConnection}: plain JDK code, JAX-WS / SOAP clients, Feign's default
 * client and Spring's {@code SimpleClientHttpRequestFactory} all end up here. HTTPS connections delegate to the same
 * class, so the content is seen before it is encrypted.
 */
final class UrlConnectionCapture {
    /** Never references the connection or its streams strongly: it is the value of a weak map keyed by the connection. */
    private static final class State {
        final Exchange exchange;
        WeakReference<TeeOutputStream> output;
        WeakReference<TeeInputStream> input;
        boolean responseSeen;

        State(Exchange exchange) {
            this.exchange = exchange;
        }
    }

    private final Sender sender;
    private final int bodyLimit;
    private final Map<Object, State> states = Collections.synchronizedMap(new WeakHashMap<Object, State>());

    UrlConnectionCapture(Sender sender, int bodyLimit) {
        this.sender = sender;
        this.bodyLimit = bodyLimit;
    }

    void start(Object connection) {
        state(connection);
    }

    Object output(Object connection, Object stream) {
        if (!(stream instanceof OutputStream)) return stream;
        State state = state(connection);
        synchronized (state) {
            TeeOutputStream existing = state.output == null ? null : state.output.get();
            if (existing != null && existing.target == stream) return existing;
            TeeOutputStream tee = new TeeOutputStream((OutputStream) stream, state.exchange.requestBody);
            state.output = new WeakReference<TeeOutputStream>(tee);
            return tee;
        }
    }

    Object input(Object connection, Object stream, Throwable thrown) {
        if (stream == null && thrown == null) return null; // getErrorStream() without an error
        final State state = state(connection);
        final Exchange exchange = state.exchange;
        synchronized (state) {
            if (!state.responseSeen) {
                state.responseSeen = true;
                exchange.method = Reflect.string(connection, "getRequestMethod");
                exchange.requestHeaders = requestHeaders(connection);
                int status;
                if (thrown == null) {
                    status = Reflect.integer(connection, "getResponseCode", 0); // already received: no I/O
                } else {
                    // Asking through the API would retry a failed connection; read what is already known.
                    Object code = Reflect.field(connection, "responseCode");
                    status = code instanceof Integer ? (Integer) code : -1;
                }
                if (status > 0) {
                    exchange.status = status;
                    exchange.responseHeaders = Exchange.headers(Reflect.quiet(connection, "getHeaderFields"));
                } else {
                    exchange.error = String.valueOf(thrown);
                    exchange.finish();
                }
                sender.send(exchange);
            }
            if (!(stream instanceof InputStream)) return stream;
            TeeInputStream existing = state.input == null ? null : state.input.get();
            if (existing != null && existing.source == stream) return existing;
            TeeInputStream tee = new TeeInputStream((InputStream) stream, exchange.responseBody, new Runnable() {
                @Override
                public void run() {
                    exchange.finish();
                    sender.send(exchange);
                }
            });
            state.input = new WeakReference<TeeInputStream>(tee);
            return tee;
        }
    }

    void disconnect(Object connection) {
        State state = states.get(connection);
        if (state == null) return;
        boolean report;
        synchronized (state) {
            report = state.responseSeen && !state.exchange.finished();
        }
        if (report) {
            state.exchange.finish();
            sender.send(state.exchange);
        }
    }

    private State state(Object connection) {
        State state = states.get(connection);
        if (state != null) return state;
        Exchange exchange = new Exchange(Exchange.OUT, "HttpURLConnection", bodyLimit);
        exchange.method = Reflect.string(connection, "getRequestMethod");
        exchange.url = Reflect.string(connection, "getURL");
        state = new State(exchange);
        synchronized (states) {
            State raced = states.get(connection);
            if (raced != null) return raced;
            states.put(connection, state);
        }
        return state;
    }

    /**
     * The headers as they went on the wire, including the ones the API hides (Authorization) and the ones the JDK
     * adds (Host, Content-Length). They live in the private {@code requests} field of the JDK implementation.
     */
    private static List<String[]> requestHeaders(Object connection) {
        Object requests = Reflect.field(connection, "requests");
        Object map = Reflect.quiet(requests, "getHeaders");
        List<String[]> headers = Exchange.headers(map);
        // The request line is stored as a header name with no value; drop it if it slipped through.
        for (int i = headers.size() - 1; i >= 0; i--) {
            if (headers.get(i)[0].indexOf(' ') >= 0) headers.remove(i);
        }
        return headers;
    }
}
