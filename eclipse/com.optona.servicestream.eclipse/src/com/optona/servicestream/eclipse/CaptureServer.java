package com.optona.servicestream.eclipse;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Loopback listener the capture agent reports to: one JSON object per line, the first one a hello with the token. */
final class CaptureServer {
    private final ExchangeStore store;
    private final String token;
    private ServerSocket server;

    CaptureServer(ExchangeStore store, String token) {
        this.store = store;
        this.token = token;
    }

    /** Opens a random loopback port and returns it. */
    synchronized int start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        ServerSocket listening = server;
        Thread thread = new Thread(() -> {
            while (!listening.isClosed()) {
                try {
                    Socket socket = listening.accept();
                    Thread reader = new Thread(() -> read(socket), "ServiceStream-agent");
                    reader.setDaemon(true);
                    reader.start();
                } catch (IOException e) {
                    return; // closed
                }
            }
        }, "ServiceStream-listener");
        thread.setDaemon(true);
        thread.start();
        return server.getLocalPort();
    }

    @SuppressWarnings("unchecked")
    private void read(Socket socket) {
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {
            boolean greeted = false;
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) continue; // keep-alive
                Object message;
                try {
                    message = MiniJson.parse(line);
                } catch (RuntimeException e) {
                    continue;
                }
                if (!(message instanceof Map)) continue;
                Map<String, Object> json = (Map<String, Object>) message;
                if (!greeted) {
                    if (!json.containsKey("hello") || !token.equals(json.get("token"))) return;
                    greeted = true;
                    Activator.info("agent connected: " + json.get("name"));
                    continue;
                }
                try {
                    Exchange exchange = new Exchange(json);
                    if (exchange.isValid()) store.upsert(exchange);
                } catch (RuntimeException e) {
                    // One bad line (or a view closing meanwhile) must not drop the connection and the lines after it.
                    Activator.info("unreadable line: " + e);
                }
            }
        } catch (IOException e) {
            // the application ended
        }
    }

    synchronized void stop() {
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
            // closing
        }
    }
}
