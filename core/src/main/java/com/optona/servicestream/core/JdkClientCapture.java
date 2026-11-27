package com.optona.servicestream.core;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * Outgoing calls through {@code java.net.http.HttpClient} (Java 11+), which Spring's RestClient and RestTemplate use
 * by default on recent Spring Boot versions. The agent is compiled for Java 8, so the API is reached through
 * reflection and dynamic proxies of its public interfaces.
 */
final class JdkClientCapture {
    private final Sender sender;
    private final int bodyLimit;

    JdkClientCapture(Sender sender, int bodyLimit) {
        this.sender = sender;
        this.bodyLimit = bodyLimit;
    }

    /** Returns {@code {exchange, request, bodyHandler}}. */
    Object[] enter(Object request, Object bodyHandler) throws Exception {
        if (request == null || bodyHandler == null) return null;
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        Class<?> handlerType = Class.forName("java.net.http.HttpResponse$BodyHandler", false, loader);
        Class<?> subscriberType = Class.forName("java.net.http.HttpResponse$BodySubscriber", false, loader);

        Exchange exchange = new Exchange(Exchange.OUT, "java.net.http", bodyLimit);
        exchange.method = Reflect.string(request, "method");
        exchange.url = Reflect.string(request, "uri");
        exchange.requestHeaders = Exchange.headers(Reflect.quiet(Reflect.quiet(request, "headers"), "map"));

        Object sent = request;
        Object publisher = Reflect.quiet(request, "bodyPublisher");
        if (publisher instanceof Optional && ((Optional<?>) publisher).isPresent()) {
            try {
                sent = withTeedBody(request, ((Optional<?>) publisher).get(), exchange, loader);
            } catch (Throwable t) {
                Log.debug("java.net.http request body not captured", t);
                exchange.requestBody.note("Request body could not be captured");
            }
        }
        Object handler = Proxy.newProxyInstance(handlerType.getClassLoader() == null ? loader : handlerType.getClassLoader(),
                new Class<?>[] {handlerType}, new HandlerProxy(bodyHandler, subscriberType, exchange));
        return new Object[] {exchange, sent, handler};
    }

    void exit(Object token, Object future, Throwable thrown) {
        final Exchange exchange = (Exchange) token;
        if (thrown != null || !(future instanceof CompletableFuture)) {
            fail(exchange, thrown);
            return;
        }
        ((CompletableFuture<?>) future).whenComplete(new BiConsumer<Object, Throwable>() {
            @Override
            public void accept(Object response, Throwable error) {
                if (error != null) {
                    Throwable cause = error.getCause() != null ? error.getCause() : error;
                    fail(exchange, cause);
                } else if (!exchange.finished()) {
                    if (exchange.status == 0) exchange.status = Reflect.integer(response, "statusCode", 0);
                    exchange.finish();
                    sender.send(exchange);
                }
            }
        });
    }

    private void fail(Exchange exchange, Throwable error) {
        if (exchange.finished()) return;
        exchange.error = String.valueOf(error);
        exchange.finish();
        sender.send(exchange);
    }

    /**
     * A request is immutable and its body can usually be read only once, so the request is rebuilt with a publisher
     * that copies the bytes as the client pulls them.
     */
    private Object withTeedBody(Object request, Object publisher, Exchange exchange, ClassLoader loader) throws Exception {
        Class<?> requestType = Class.forName("java.net.http.HttpRequest", false, loader);
        Class<?> publisherType = Class.forName("java.net.http.HttpRequest$BodyPublisher", false, loader);
        Class<?> subscriberType = Class.forName("java.util.concurrent.Flow$Subscriber", false, loader);
        Object teed = Proxy.newProxyInstance(loader, new Class<?>[] {publisherType},
                new PublisherProxy(publisher, subscriberType, exchange.requestBody));

        Object builder = requestType.getMethod("newBuilder").invoke(null);
        Reflect.call(builder, "uri", Reflect.call(request, "uri"));
        Reflect.call(builder, "method", Reflect.call(request, "method"), teed);
        Object headers = Reflect.quiet(Reflect.quiet(request, "headers"), "map");
        if (headers instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) headers).entrySet()) {
                for (Object value : (List<?>) e.getValue()) Reflect.call(builder, "header", e.getKey(), value);
            }
        }
        Object timeout = Reflect.call(request, "timeout");
        if (timeout instanceof Optional && ((Optional<?>) timeout).isPresent()) {
            Reflect.call(builder, "timeout", ((Optional<?>) timeout).get());
        }
        Object version = Reflect.call(request, "version");
        if (version instanceof Optional && ((Optional<?>) version).isPresent()) {
            Reflect.call(builder, "version", ((Optional<?>) version).get());
        }
        Reflect.call(builder, "expectContinue", Reflect.call(request, "expectContinue"));
        return Reflect.call(builder, "build");
    }

    private static Object delegate(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args, Object delegate) {
        String name = method.getName();
        if (name.equals("equals")) return proxy == args[0];
        if (name.equals("hashCode")) return System.identityHashCode(proxy);
        return String.valueOf(delegate);
    }

    /** {@code BodyPublisher}: hands the client's subscriber a copying one. */
    private static final class PublisherProxy implements InvocationHandler {
        private final Object publisher;
        private final Class<?> subscriberType;
        private final Capture capture;

        PublisherProxy(Object publisher, Class<?> subscriberType, Capture capture) {
            this.publisher = publisher;
            this.subscriberType = subscriberType;
            this.capture = capture;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) return objectMethod(proxy, method, args, publisher);
            if (method.getName().equals("subscribe") && args != null && args.length == 1 && args[0] != null) {
                final Object subscriber = args[0];
                capture.set(null); // a retry subscribes again: start over
                Object teed = Proxy.newProxyInstance(subscriberType.getClassLoader() == null
                                ? ClassLoader.getSystemClassLoader() : subscriberType.getClassLoader(),
                        new Class<?>[] {subscriberType}, new InvocationHandler() {
                            @Override
                            public Object invoke(Object p, Method m, Object[] a) throws Throwable {
                                if (m.getDeclaringClass() == Object.class) return objectMethod(p, m, a, subscriber);
                                if (m.getName().equals("onNext") && a[0] instanceof ByteBuffer) capture.write((ByteBuffer) a[0]);
                                return delegate(m, subscriber, a);
                            }
                        });
                return delegate(method, publisher, new Object[] {teed});
            }
            return delegate(method, publisher, args);
        }
    }

    /** {@code BodyHandler}: records status and headers, then wraps the subscriber that receives the body. */
    private final class HandlerProxy implements InvocationHandler {
        private final Object handler;
        private final Class<?> subscriberType;
        private final Exchange exchange;

        HandlerProxy(Object handler, Class<?> subscriberType, Exchange exchange) {
            this.handler = handler;
            this.subscriberType = subscriberType;
            this.exchange = exchange;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) return objectMethod(proxy, method, args, handler);
            final Object subscriber = delegate(method, handler, args);
            if (!method.getName().equals("apply") || subscriber == null) return subscriber;
            try {
                Object info = args[0];
                exchange.status = Reflect.integer(info, "statusCode", 0);
                exchange.responseHeaders = Exchange.headers(Reflect.quiet(Reflect.quiet(info, "headers"), "map"));
                exchange.responseBody.set(null);
                sender.send(exchange);
            } catch (Throwable t) {
                Log.debug("java.net.http response info", t);
            }
            return Proxy.newProxyInstance(ClassLoader.getSystemClassLoader(), new Class<?>[] {subscriberType},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object p, Method m, Object[] a) throws Throwable {
                            if (m.getDeclaringClass() == Object.class) return objectMethod(p, m, a, subscriber);
                            String name = m.getName();
                            try {
                                if (name.equals("onNext") && a[0] instanceof List) {
                                    for (Object buffer : (List<?>) a[0]) {
                                        if (buffer instanceof ByteBuffer) exchange.responseBody.write((ByteBuffer) buffer);
                                    }
                                } else if (name.equals("onComplete")) {
                                    exchange.finish();
                                    sender.send(exchange);
                                } else if (name.equals("onError")) {
                                    fail(exchange, (Throwable) a[0]);
                                }
                            } catch (Throwable t) {
                                Log.debug("java.net.http response body", t);
                            }
                            return delegate(m, subscriber, a);
                        }
                    });
        }
    }
}
