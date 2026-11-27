package com.optona.servicestream.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

/**
 * Incoming requests, javax.servlet and jakarta.servlet alike. The outermost filter chain or servlet call on a thread
 * opens the exchange; bodies are copied from the container's servlet streams while that call is on the stack.
 */
final class ServletCapture {
    private static final String ATTRIBUTE = "com.optona.servicestream.exchange";

    private final Sender sender;
    private final int bodyLimit;
    private final ThreadLocal<Exchange> current = new ThreadLocal<Exchange>();

    ServletCapture(Sender sender, int bodyLimit) {
        this.sender = sender;
        this.bodyLimit = bodyLimit;
    }

    Object enter(Object request, Object response) {
        if (current.get() != null) return null; // nested: filter -> servlet, forward, include
        String method = Reflect.string(request, "getMethod");
        if (method == null) return null; // not an HTTP request
        Object carried = Reflect.quiet(request, "getAttribute", ATTRIBUTE);
        Exchange exchange;
        if (carried instanceof Exchange) {
            exchange = (Exchange) carried; // async re-dispatch of a request seen before
        } else {
            exchange = new Exchange(Exchange.IN, "servlet", bodyLimit);
            exchange.method = method;
            Object url = Reflect.quiet(request, "getRequestURL");
            String query = Reflect.string(request, "getQueryString");
            exchange.url = url + (query == null || query.isEmpty() ? "" : "?" + query);
            exchange.remote = Reflect.string(request, "getRemoteAddr");
            exchange.requestHeaders = requestHeaders(request);
            Reflect.quiet(request, "setAttribute", ATTRIBUTE, exchange);
        }
        current.set(exchange);
        return exchange;
    }

    void exit(Object token, Object request, Object response, Throwable thrown) {
        if (!(token instanceof Exchange)) return;
        Exchange exchange = (Exchange) token;
        current.remove();
        boolean async = thrown == null && Reflect.bool(request, "isAsyncStarted");
        int status = Reflect.integer(response, "getStatus", 0);
        if (thrown != null) {
            exchange.error = thrown.toString();
            if (status < 400) status = 500; // the container turns the exception into a 500 after we return
        }
        exchange.status = status;
        exchange.responseHeaders = responseHeaders(response);
        if (exchange.requestBody.isEmpty()) formBody(exchange, request);
        if (!async) {
            exchange.finish();
            Reflect.quiet(request, "removeAttribute", ATTRIBUTE);
        }
        // An async request is reported now as pending and again when it is dispatched back to the container.
        sender.send(exchange);
    }

    void read(byte[] buffer, int offset, int length) {
        Exchange exchange = current.get();
        if (exchange == null) return;
        if (buffer == null) exchange.requestBody.write(offset);
        else exchange.requestBody.write(buffer, offset, length);
    }

    void write(byte[] buffer, int offset, int length) {
        Exchange exchange = current.get();
        if (exchange == null) return;
        if (buffer == null) exchange.responseBody.write(offset);
        else exchange.responseBody.write(buffer, offset, length);
    }

    private static List<String[]> requestHeaders(Object request) {
        List<String[]> headers = new ArrayList<String[]>();
        Object names = Reflect.quiet(request, "getHeaderNames");
        if (!(names instanceof Enumeration)) return headers;
        for (Enumeration<?> e = (Enumeration<?>) names; e.hasMoreElements(); ) {
            String name = String.valueOf(e.nextElement());
            Object values = Reflect.quiet(request, "getHeaders", name);
            if (values instanceof Enumeration) {
                for (Enumeration<?> v = (Enumeration<?>) values; v.hasMoreElements(); ) {
                    headers.add(new String[] {name, String.valueOf(v.nextElement())});
                }
            }
        }
        return headers;
    }

    private static List<String[]> responseHeaders(Object response) {
        List<String[]> headers = new ArrayList<String[]>();
        boolean contentType = false;
        Object names = Reflect.quiet(response, "getHeaderNames");
        if (names instanceof Collection) {
            for (Object n : (Collection<?>) names) {
                String name = String.valueOf(n);
                if (name.equalsIgnoreCase("Content-Type")) contentType = true;
                Object values = Reflect.quiet(response, "getHeaders", name);
                if (values instanceof Collection) {
                    for (Object v : (Collection<?>) values) headers.add(new String[] {name, String.valueOf(v)});
                }
            }
        }
        // Containers keep the content type outside the header list.
        String type = Reflect.string(response, "getContentType");
        if (!contentType && type != null) headers.add(new String[] {"Content-Type", type});
        return headers;
    }

    /**
     * Form posts are parsed by the container without going through the servlet stream. The body is rebuilt from the
     * parameters so the request can be sent again; query string parameters are left out.
     */
    private static void formBody(Exchange exchange, Object request) {
        String type = Reflect.string(request, "getContentType");
        if (type == null || !type.toLowerCase().startsWith("application/x-www-form-urlencoded")) return;
        Object map = Reflect.quiet(request, "getParameterMap");
        if (!(map instanceof Map)) return;
        String query = Reflect.string(request, "getQueryString");
        String inQuery = query == null ? "" : "&" + query + "&";
        StringBuilder body = new StringBuilder();
        try {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) {
                if (!(e.getValue() instanceof String[])) continue;
                String name = java.net.URLEncoder.encode(String.valueOf(e.getKey()), "UTF-8");
                for (String value : (String[]) e.getValue()) {
                    String pair = name + "=" + java.net.URLEncoder.encode(value, "UTF-8");
                    if (inQuery.contains("&" + pair + "&")) continue;
                    if (body.length() > 0) body.append('&');
                    body.append(pair);
                }
            }
            if (body.length() > 0) exchange.requestBody.set(body.toString().getBytes("UTF-8"));
        } catch (Exception ignored) {
        }
    }
}
