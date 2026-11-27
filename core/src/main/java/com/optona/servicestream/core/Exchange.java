package com.optona.servicestream.core;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** One HTTP request with its response, incoming or outgoing. Sent to the IDE as a single JSON line. */
final class Exchange {
    static final String IN = "in";
    static final String OUT = "out";

    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final String RUN = Long.toString(System.currentTimeMillis(), 36);

    final String id = RUN + "-" + SEQUENCE.incrementAndGet();
    final String direction;
    /** What produced it: servlet, HttpURLConnection, java.net.http, Apache HttpClient, OkHttp. */
    final String client;
    final long startedAt = System.currentTimeMillis();
    private final long startNanos = System.nanoTime();

    volatile String method;
    volatile String url;
    volatile String remote;
    volatile String error;
    volatile int status;
    volatile List<String[]> requestHeaders = Collections.emptyList();
    volatile List<String[]> responseHeaders = Collections.emptyList();
    final Capture requestBody;
    final Capture responseBody;
    private volatile long durationMs = -1;

    Exchange(String direction, String client, int bodyLimit) {
        this.direction = direction;
        this.client = client;
        this.requestBody = new Capture(bodyLimit);
        this.responseBody = new Capture(bodyLimit);
    }

    /** Marks the exchange complete; the first call fixes the duration. */
    void finish() {
        if (durationMs < 0) durationMs = (System.nanoTime() - startNanos) / 1000000L;
    }

    boolean finished() {
        return durationMs >= 0;
    }

    /** Header map as returned by most APIs: name to a list of values, or to a single value. */
    static List<String[]> headers(Object map) {
        List<String[]> out = new ArrayList<String[]>();
        if (!(map instanceof Map)) return out;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            String name = e.getKey().toString();
            if (e.getValue() instanceof Collection) {
                for (Object v : (Collection<?>) e.getValue()) {
                    if (v != null) out.add(new String[] {name, v.toString()});
                }
            } else {
                out.add(new String[] {name, e.getValue().toString()});
            }
        }
        return out;
    }

    String toJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        string(sb, "id", id).append(',');
        string(sb, "dir", direction).append(',');
        string(sb, "client", client).append(',');
        sb.append("\"t\":").append(startedAt).append(',');
        long duration = durationMs;
        sb.append("\"done\":").append(duration >= 0).append(',');
        sb.append("\"dur\":").append(duration >= 0 ? duration : (System.nanoTime() - startNanos) / 1000000L).append(',');
        string(sb, "method", method).append(',');
        string(sb, "url", url).append(',');
        string(sb, "remote", remote).append(',');
        string(sb, "err", error).append(',');
        sb.append("\"status\":").append(status).append(',');
        headers(sb, "reqH", requestHeaders).append(',');
        body(sb, "req", requestBody).append(',');
        headers(sb, "resH", responseHeaders).append(',');
        body(sb, "res", responseBody);
        return sb.append('}').toString();
    }

    private static StringBuilder body(StringBuilder sb, String prefix, Capture capture) {
        byte[] bytes = capture.bytes();
        string(sb, prefix + "B", Base64.getEncoder().encodeToString(bytes)).append(',');
        sb.append('"').append(prefix).append("Size\":").append(capture.total()).append(',');
        return string(sb, prefix + "Note", capture.note());
    }

    private static StringBuilder headers(StringBuilder sb, String name, List<String[]> headers) {
        sb.append('"').append(name).append("\":[");
        boolean first = true;
        for (String[] h : headers) {
            if (!first) sb.append(',');
            first = false;
            sb.append('[');
            quote(sb, h[0]).append(',');
            quote(sb, h[1]).append(']');
        }
        return sb.append(']');
    }

    private static StringBuilder string(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":");
        return value == null ? sb.append("null") : quote(sb, value);
    }

    private static StringBuilder quote(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20 || c > 0x7e) {
                        sb.append("\\u");
                        String hex = Integer.toHexString(c);
                        for (int pad = hex.length(); pad < 4; pad++) sb.append('0');
                        sb.append(hex);
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"');
    }
}
