package com.optona.servicestream.eclipse;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One captured HTTP request with its response. Wraps the JSON object the agent sent (the same object an export file
 * holds), so exporting writes back exactly what was captured.
 */
final class Exchange {
    static final String IN = "in";
    static final String OUT = "out";

    final Map<String, Object> json;
    final String id;
    final String dir;
    private byte[] requestBytes;
    private byte[] responseBytes;

    Exchange(Map<String, Object> json) {
        this.json = json;
        this.id = string("id");
        this.dir = string("dir");
    }

    boolean isValid() {
        return id != null && (IN.equals(dir) || OUT.equals(dir));
    }

    String string(String key) {
        Object value = json.get(key);
        return value instanceof String ? (String) value : null;
    }

    long number(String key) {
        Object value = json.get(key);
        return value instanceof MiniJson.Num ? ((MiniJson.Num) value).longValue() : 0;
    }

    boolean done() {
        return Boolean.TRUE.equals(json.get("done"));
    }

    String method() {
        String method = string("method");
        return method == null ? "" : method;
    }

    String url() {
        String url = string("url");
        return url == null ? "" : url;
    }

    int status() {
        return (int) number("status");
    }

    String error() {
        return string("err");
    }

    /** What the Via column shows: the caller for incoming requests, the HTTP client for outgoing calls. */
    String via() {
        String value = string(IN.equals(dir) ? "remote" : "client");
        return value == null ? "" : value;
    }

    List<String[]> requestHeaders() {
        return headers("reqH");
    }

    List<String[]> responseHeaders() {
        return headers("resH");
    }

    private List<String[]> headers(String key) {
        List<String[]> out = new ArrayList<>();
        Object value = json.get(key);
        if (!(value instanceof List)) return out;
        for (Object pair : (List<?>) value) {
            if (pair instanceof List && ((List<?>) pair).size() == 2) {
                List<?> p = (List<?>) pair;
                out.add(new String[] {String.valueOf(p.get(0)), String.valueOf(p.get(1))});
            }
        }
        return out;
    }

    byte[] requestBody() {
        if (requestBytes == null) requestBytes = decode(string("reqB"));
        return requestBytes;
    }

    byte[] responseBody() {
        if (responseBytes == null) responseBytes = decode(string("resB"));
        return responseBytes;
    }

    /** The part of the URL after scheme and host, for the list of incoming requests. */
    String path() {
        String url = url();
        int scheme = url.indexOf("://");
        int slash = scheme < 0 ? -1 : url.indexOf('/', scheme + 3);
        return slash < 0 ? url : url.substring(slash);
    }

    static String header(List<String[]> headers, String name) {
        for (String[] h : headers) {
            if (name.equalsIgnoreCase(h[0])) return h[1];
        }
        return null;
    }

    static Charset charset(String contentType) {
        if (contentType != null) {
            int at = contentType.toLowerCase(Locale.ROOT).indexOf("charset=");
            if (at >= 0) {
                String name = contentType.substring(at + 8).trim();
                int end = name.indexOf(';');
                if (end >= 0) name = name.substring(0, end);
                try {
                    return Charset.forName(name.replace("\"", "").trim());
                } catch (Exception ignored) {
                    // unknown charset: UTF-8
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static byte[] decode(String base64) {
        if (base64 == null || base64.isEmpty()) return new byte[0];
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }
}
