package com.optona.servicestream.core;

import com.optona.servicestream.boot.Hooks;

/** Routes the calls coming from instrumented code to the capture of the matching technology. */
final class Traffic implements Hooks.Handler {
    private final ServletCapture servlet;
    private final UrlConnectionCapture urlConnection;
    private final JdkClientCapture jdkClient;
    private final ApacheCapture apache;
    private final OkHttpCapture okHttp;

    Traffic(Sender sender, int bodyLimit) {
        servlet = new ServletCapture(sender, bodyLimit);
        urlConnection = new UrlConnectionCapture(sender, bodyLimit);
        jdkClient = new JdkClientCapture(sender, bodyLimit);
        apache = new ApacheCapture(sender, bodyLimit);
        okHttp = new OkHttpCapture(sender, bodyLimit);
    }

    @Override
    public Object servletEnter(Object request, Object response) {
        return servlet.enter(request, response);
    }

    @Override
    public void servletExit(Object token, Object request, Object response, Throwable thrown) {
        servlet.exit(token, request, response, thrown);
    }

    @Override
    public void servletRead(byte[] buffer, int offset, int length) {
        servlet.read(buffer, offset, length);
    }

    @Override
    public void servletWrite(byte[] buffer, int offset, int length) {
        servlet.write(buffer, offset, length);
    }

    @Override
    public void urlConnectionStart(Object connection) {
        urlConnection.start(connection);
    }

    @Override
    public Object urlConnectionOutput(Object connection, Object stream) {
        return urlConnection.output(connection, stream);
    }

    @Override
    public Object urlConnectionInput(Object connection, Object stream, Throwable thrown) {
        return urlConnection.input(connection, stream, thrown);
    }

    @Override
    public void urlConnectionDisconnect(Object connection) {
        urlConnection.disconnect(connection);
    }

    @Override
    public Object[] jdkClientEnter(Object request, Object bodyHandler) {
        try {
            return jdkClient.enter(request, bodyHandler);
        } catch (Exception e) {
            Log.debug("java.net.http", e);
            return null;
        }
    }

    @Override
    public void jdkClientExit(Object token, Object future, Throwable thrown) {
        jdkClient.exit(token, future, thrown);
    }

    @Override
    public Object apacheEnter(Object target, Object request) {
        return apache.enter(target, request);
    }

    @Override
    public void apacheExit(Object token, Object request, Object response, Throwable thrown) {
        apache.exit(token, request, response, thrown);
    }

    @Override
    public Object okHttpEnter(Object call) {
        return okHttp.enter(call);
    }

    @Override
    public void okHttpExit(Object token, Object call, Object response, Throwable thrown) {
        okHttp.exit(token, call, response, thrown);
    }
}
