package com.optona.servicestream;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One captured HTTP request with its response. Field names match the JSON line the agent sends; Gson fills them.
 */
public final class Exchange {
    public static final String IN = "in";
    public static final String OUT = "out";

    String id;
    String dir;
    String client;
    long t;
    boolean done;
    long dur;
    String method;
    String url;
    String remote;
    String err;
    int status;
    List<List<String>> reqH;
    String reqB;
    long reqSize;
    String reqNote;
    List<List<String>> resH;
    String resB;
    long resSize;
    String resNote;

    private transient byte[] requestBytes;
    private transient byte[] responseBytes;

    boolean isValid() {
        return id != null && (IN.equals(dir) || OUT.equals(dir));
    }

    List<List<String>> requestHeaders() {
        return reqH == null ? Collections.emptyList() : reqH;
    }

    List<List<String>> responseHeaders() {
        return resH == null ? Collections.emptyList() : resH;
    }

    byte[] requestBody() {
        if (requestBytes == null) requestBytes = decode(reqB);
        return requestBytes;
    }

    byte[] responseBody() {
        if (responseBytes == null) responseBytes = decode(resB);
        return responseBytes;
    }

    String requestContentType() {
        return header(requestHeaders(), "Content-Type");
    }

    String responseContentType() {
        return header(responseHeaders(), "Content-Type");
    }

    /** The part of the URL after scheme and host, for the list. */
    String path() {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        int slash = scheme < 0 ? -1 : url.indexOf('/', scheme + 3);
        return slash < 0 ? url : url.substring(slash);
    }

    String host() {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        if (scheme < 0) return "";
        int slash = url.indexOf('/', scheme + 3);
        return slash < 0 ? url.substring(scheme + 3) : url.substring(scheme + 3, slash);
    }

    static String header(List<List<String>> headers, String name) {
        for (List<String> h : headers) {
            if (h.size() == 2 && name.equalsIgnoreCase(h.get(0))) return h.get(1);
        }
        return null;
    }

    static Charset charset(String contentType) {
        if (contentType != null) {
            String lower = contentType.toLowerCase(Locale.ROOT);
            int at = lower.indexOf("charset=");
            if (at >= 0) {
                String name = contentType.substring(at + 8).trim();
                int end = name.indexOf(';');
                if (end >= 0) name = name.substring(0, end);
                name = name.replace("\"", "").trim();
                try {
                    return Charset.forName(name);
                } catch (Exception ignored) {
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
