package com.optona.servicestream.core;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Delivers exchanges to the IDE over a loopback socket, one JSON object per line. The application threads only put
 * a string on a bounded queue; when the IDE is not listening the oldest lines are dropped.
 */
final class Sender implements Runnable {
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private final int port;
    private final String hello;
    private final boolean echo;
    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<String>(2000);

    Sender(int port, String token, String project, String name, boolean echo) {
        this.port = port;
        this.echo = echo;
        this.hello = "{\"hello\":1,\"token\":" + quote(token) + ",\"project\":" + quote(project)
                + ",\"name\":" + quote(name) + "}";
    }

    void start() {
        if (port <= 0) return;
        Thread thread = new Thread(this, "ServiceStream-sender");
        thread.setDaemon(true);
        thread.start();
    }

    void send(Exchange exchange) {
        if (echo) {
            Log.info(exchange.direction + " " + exchange.method + " " + exchange.url + " -> "
                    + (exchange.error != null ? exchange.error : String.valueOf(exchange.status))
                    + " (" + exchange.client + ", request " + exchange.requestBody.total() + " B, response "
                    + exchange.responseBody.total() + " B" + (exchange.finished() ? "" : ", pending") + ")");
        }
        if (port <= 0) return;
        String line = exchange.toJson();
        while (!queue.offer(line)) queue.poll();
    }

    @Override
    public void run() {
        while (true) {
            Socket socket = null;
            try {
                socket = new Socket(InetAddress.getLoopbackAddress(), port);
                socket.setTcpNoDelay(true);
                OutputStream out = socket.getOutputStream();
                out.write((hello + "\n").getBytes(UTF_8));
                out.flush();
                while (true) {
                    String line = queue.poll(15, TimeUnit.SECONDS);
                    // An empty line is a keep-alive; it also detects an IDE that went away.
                    out.write(((line == null ? "" : line) + "\n").getBytes(UTF_8));
                    out.flush();
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                // IDE not listening (yet): retry.
            } finally {
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static String quote(String value) {
        if (value == null) return "null";
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
