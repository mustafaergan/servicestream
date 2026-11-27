package com.optona.servicestream.core;

/** Outgoing calls through OkHttp 3, 4 and 5 (also used by Retrofit and, optionally, Feign). */
final class OkHttpCapture {
    private final Sender sender;
    private final int bodyLimit;

    OkHttpCapture(Sender sender, int bodyLimit) {
        this.sender = sender;
        this.bodyLimit = bodyLimit;
    }

    Object enter(Object call) {
        return new Exchange(Exchange.OUT, "OkHttp", bodyLimit);
    }

    void exit(Object token, Object call, Object response, Throwable thrown) {
        Exchange exchange = (Exchange) token;
        Object request = Reflect.quiet(call, "request");
        exchange.method = Reflect.string(request, "method");
        exchange.url = Reflect.string(request, "url");
        exchange.requestHeaders = Exchange.headers(Reflect.quiet(Reflect.quiet(request, "headers"), "toMultimap"));
        Object body = Reflect.quiet(request, "body");
        Object contentType = Reflect.quiet(body, "contentType"); // travels with the body, not with the headers
        if (contentType != null) {
            boolean present = false;
            for (String[] h : exchange.requestHeaders) present |= h[0].equalsIgnoreCase("Content-Type");
            if (!present) exchange.requestHeaders.add(new String[] {"Content-Type", contentType.toString()});
        }
        requestBody(exchange, body);

        if (thrown != null || response == null) {
            exchange.error = String.valueOf(thrown);
        } else {
            exchange.status = Reflect.integer(response, "code", 0);
            exchange.responseHeaders = Exchange.headers(Reflect.quiet(Reflect.quiet(response, "headers"), "toMultimap"));
            String type = Reflect.string(response, "header", "Content-Type");
            if (type != null && type.toLowerCase().startsWith("text/event-stream")) {
                // Peeking would block until the stream ends.
                exchange.responseBody.note("Event stream: body not captured");
            } else {
                try {
                    // A copy of the first bytes; the caller still reads the whole body.
                    Object peeked = Reflect.call(response, "peekBody", (long) bodyLimit);
                    Object bytes = Reflect.call(peeked, "bytes");
                    if (bytes instanceof byte[]) exchange.responseBody.set((byte[]) bytes);
                } catch (Throwable t) {
                    Log.debug("OkHttp response body not captured", t);
                }
            }
        }
        exchange.finish();
        sender.send(exchange);
    }

    private static void requestBody(Exchange exchange, Object body) {
        if (body == null) return;
        if (Reflect.bool(body, "isOneShot") || Reflect.bool(body, "isDuplex")) {
            exchange.requestBody.note("Request body is a one-shot stream and was not captured");
            return;
        }
        try {
            Class<?> bufferType = Class.forName("okio.Buffer", true, body.getClass().getClassLoader());
            Object buffer = bufferType.getConstructor().newInstance();
            Reflect.call(body, "writeTo", buffer);
            Object bytes = Reflect.call(buffer, "readByteArray");
            if (bytes instanceof byte[]) exchange.requestBody.set((byte[]) bytes);
        } catch (Throwable t) {
            Log.debug("OkHttp request body not captured", t);
            exchange.requestBody.note("Request body could not be captured");
        }
    }
}
