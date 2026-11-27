package com.optona.servicestream.core;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Outgoing calls through Apache HttpClient 4 ({@code org.apache.http}) and 5 ({@code org.apache.hc}). */
final class ApacheCapture {
    private static final String ENTITY_4 = "org.apache.http.HttpEntity";
    private static final String ENTITY_5 = "org.apache.hc.core5.http.HttpEntity";

    private final Sender sender;
    private final int bodyLimit;

    ApacheCapture(Sender sender, int bodyLimit) {
        this.sender = sender;
        this.bodyLimit = bodyLimit;
    }

    Object enter(Object target, Object request) {
        if (request == null) return null;
        Exchange exchange = new Exchange(Exchange.OUT, "Apache HttpClient", bodyLimit);
        Object requestLine = Reflect.quiet(request, "getRequestLine"); // version 4 only
        String method = Reflect.string(request, "getMethod");
        exchange.method = method != null ? method : Reflect.string(requestLine, "getMethod");
        exchange.url = url(target, request, requestLine);

        Object entity = Reflect.quiet(request, "getEntity");
        if (entity != null) {
            if (Reflect.bool(entity, "isRepeatable")) {
                try {
                    Reflect.call(entity, "writeTo", new TeeOutputStream(null, exchange.requestBody));
                } catch (Throwable t) {
                    exchange.requestBody.note("Request body could not be captured");
                }
            } else {
                exchange.requestBody.note("Request body is a one-shot stream and was not captured");
            }
        }
        return exchange;
    }

    void exit(Object token, Object request, final Object response, Throwable thrown) {
        final Exchange exchange = (Exchange) token;
        exchange.requestHeaders = withContentType(headers(request), Reflect.quiet(request, "getEntity"));
        if (thrown != null || response == null) {
            exchange.error = String.valueOf(thrown);
            exchange.finish();
            sender.send(exchange);
            return;
        }
        int status = Reflect.integer(response, "getCode", 0); // version 5
        if (status == 0) status = Reflect.integer(Reflect.quiet(response, "getStatusLine"), "getStatusCode", 0);
        exchange.status = status;
        exchange.responseHeaders = headers(response);

        Object entity = Reflect.quiet(response, "getEntity");
        Class<?> entityType = entity == null ? null : entityType(entity.getClass());
        if (entityType == null) {
            exchange.finish();
            sender.send(exchange);
            return;
        }
        try {
            Object teed = Proxy.newProxyInstance(entityType.getClassLoader(), new Class<?>[] {entityType},
                    new EntityProxy(entity, exchange));
            Reflect.call(response, "setEntity", teed);
            sender.send(exchange); // pending: completed when the caller has read the body
        } catch (Throwable t) {
            Log.debug("Apache HttpClient response body not captured", t);
            exchange.responseBody.note("Response body could not be captured");
            exchange.finish();
            sender.send(exchange);
        }
    }

    private static Class<?> entityType(Class<?> implementation) {
        Class<?> type = Reflect.superType(implementation, ENTITY_5);
        return type != null ? type : Reflect.superType(implementation, ENTITY_4);
    }

    private static String url(Object target, Object request, Object requestLine) {
        String url = Reflect.string(request, "getUri"); // 5: absolute
        if (url == null) url = Reflect.string(request, "getURI"); // 4: HttpUriRequest
        if (url == null) url = Reflect.string(requestLine, "getUri");
        if (url == null) url = "";
        if (!url.contains("://") && target != null) {
            String base = Reflect.string(target, "toURI");
            if (base == null) base = String.valueOf(target);
            url = base + (url.startsWith("/") ? url : "/" + url);
        }
        return url;
    }

    private static List<String[]> headers(Object message) {
        List<String[]> out = new ArrayList<String[]>();
        Object headers = Reflect.quiet(message, "getHeaders"); // 5
        if (!(headers instanceof Object[])) headers = Reflect.quiet(message, "getAllHeaders"); // 4
        if (headers instanceof Object[]) {
            for (Object h : (Object[]) headers) {
                String name = Reflect.string(h, "getName");
                if (name != null) out.add(new String[] {name, String.valueOf(Reflect.quiet(h, "getValue"))});
            }
        }
        return out;
    }

    /** The content type travels with the entity, not with the headers the caller set. */
    private static List<String[]> withContentType(List<String[]> headers, Object entity) {
        if (entity == null) return headers;
        for (String[] h : headers) {
            if (h[0].equalsIgnoreCase("Content-Type")) return headers;
        }
        Object type = Reflect.quiet(entity, "getContentType"); // 5: a string, 4: a header
        if (type != null && !(type instanceof String)) type = Reflect.quiet(type, "getValue");
        if (type != null) headers.add(new String[] {"Content-Type", type.toString()});
        return headers;
    }

    /** Stands in for the response entity and copies the content as the caller consumes it. */
    private final class EntityProxy implements InvocationHandler {
        private final Object entity;
        private final Exchange exchange;
        private TeeInputStream content;

        EntityProxy(Object entity, Exchange exchange) {
            this.entity = entity;
            this.exchange = exchange;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                if (name.equals("equals")) return proxy == args[0];
                if (name.equals("hashCode")) return System.identityHashCode(proxy);
                return String.valueOf(entity);
            }
            try {
                if (name.equals("getContent") && (args == null || args.length == 0)) {
                    Object stream = method.invoke(entity);
                    if (!(stream instanceof InputStream)) return stream;
                    synchronized (this) {
                        if (content == null || content.source != stream) {
                            content = new TeeInputStream((InputStream) stream, exchange.responseBody, done());
                        }
                        return content;
                    }
                }
                if (name.equals("writeTo") && args != null && args.length == 1 && args[0] instanceof OutputStream) {
                    try {
                        return method.invoke(entity, new TeeOutputStream((OutputStream) args[0], exchange.responseBody));
                    } finally {
                        done().run();
                    }
                }
                return method.invoke(entity, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }

        private Runnable done() {
            return new Runnable() {
                @Override
                public void run() {
                    if (exchange.finished()) return;
                    exchange.finish();
                    sender.send(exchange);
                }
            };
        }
    }
}
