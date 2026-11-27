package com.optona.servicestream;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Receives the exchanges the agents report. Listens on a random loopback port; each agent connection starts with a
 * hello line carrying the token handed to it on the command line, then sends one JSON object per line.
 */
@Service(Service.Level.APP)
public final class CaptureServer implements Disposable {
    private static final Logger LOG = Logger.getInstance(CaptureServer.class);

    private final String token = UUID.randomUUID().toString().replace("-", "");
    private final Gson gson = new Gson();
    private ServerSocket server;

    public static CaptureServer getInstance() {
        return ApplicationManager.getApplication().getService(CaptureServer.class);
    }

    String token() {
        return token;
    }

    /** Starts listening on first use; returns the port, or -1 when no port could be opened. */
    synchronized int port() {
        if (server == null || server.isClosed()) {
            try {
                server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                ServerSocket listening = server;
                ApplicationManager.getApplication().executeOnPooledThread(() -> accept(listening));
            } catch (IOException e) {
                LOG.warn("Service Stream: cannot open a listener port", e);
                return -1;
            }
        }
        return server.getLocalPort();
    }

    private void accept(ServerSocket listening) {
        while (!listening.isClosed()) {
            try {
                Socket socket = listening.accept();
                ApplicationManager.getApplication().executeOnPooledThread(() -> read(socket));
            } catch (IOException e) {
                if (!listening.isClosed()) LOG.warn("Service Stream: accept failed", e);
                return;
            }
        }
    }

    private void read(Socket socket) {
        try (socket; BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String hello = in.readLine();
            if (hello == null) return;
            JsonObject first = JsonParser.parseString(hello).getAsJsonObject();
            if (!first.has("token") || first.get("token").isJsonNull() || !token.equals(first.get("token").getAsString())) return;
            String project = first.has("project") && !first.get("project").isJsonNull() ? first.get("project").getAsString() : null;
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty()) continue; // keep-alive
                try {
                    Exchange exchange = gson.fromJson(line, Exchange.class);
                    if (exchange != null && exchange.isValid()) deliver(project, exchange);
                } catch (RuntimeException e) {
                    LOG.debug("Service Stream: unreadable line", e);
                }
            }
        } catch (Exception e) {
            // The application stopped: nothing to do.
        }
    }

    private static void deliver(String projectHash, Exchange exchange) {
        Project[] open = ProjectManager.getInstance().getOpenProjects();
        for (Project p : open) {
            if (!p.isDisposed() && p.getLocationHash().equals(projectHash)) {
                ExchangeStore.getInstance(p).upsert(exchange);
                return;
            }
        }
        // Started from a project that is not open any more: show it everywhere rather than lose it.
        for (Project p : open) {
            if (!p.isDisposed()) ExchangeStore.getInstance(p).upsert(exchange);
        }
    }

    @Override
    public synchronized void dispose() {
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
        }
    }
}
