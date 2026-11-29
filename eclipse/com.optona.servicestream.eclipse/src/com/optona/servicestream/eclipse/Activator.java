package com.optona.servicestream.eclipse;

import java.security.SecureRandom;

import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.preferences.ScopedPreferenceStore;

/** Starts the capture listener and installs the agent into the JREs after the workbench starts. */
public final class Activator implements IStartup {
    static final String ID = "com.optona.servicestream.eclipse";
    static final String PREF_CAPTURE = "capture";
    static final String PREF_CONFIRM_OUTGOING = "confirmOutgoing";
    static final String PREF_MAX_BODY_KB = "maxBodyKb";
    static final String PREF_LISTENING = "listening";

    private static final ExchangeStore STORE = new ExchangeStore();
    private static IPreferenceStore preferences;
    private static CaptureServer server;
    private static int port;
    private static String token;

    static ExchangeStore store() {
        start();
        return STORE;
    }

    static synchronized IPreferenceStore preferences() {
        if (preferences == null) {
            preferences = new ScopedPreferenceStore(InstanceScope.INSTANCE, ID);
            preferences.setDefault(PREF_CAPTURE, true);
            preferences.setDefault(PREF_CONFIRM_OUTGOING, true);
            preferences.setDefault(PREF_MAX_BODY_KB, 512);
            preferences.setDefault(PREF_LISTENING, true);
        }
        return preferences;
    }

    /** Opens the capture port once per workbench; safe to call from the view and from startup. */
    static synchronized void start() {
        if (server != null) return;
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) hex.append(String.format("%02x", b));
        token = hex.toString();
        STORE.listening = preferences().getBoolean(PREF_LISTENING);
        server = new CaptureServer(STORE, token);
        try {
            port = server.start();
            info("listening for the capture agent on 127.0.0.1:" + port);
        } catch (Exception e) {
            warn("could not open the capture port", e);
        }
        applyPreferences();
    }

    /** Rewrites the JRE VM arguments to match the preferences, in a background job. */
    static void applyPreferences() {
        IPreferenceStore p = preferences();
        boolean capture = p.getBoolean(PREF_CAPTURE) && port > 0;
        int max = Math.max(1, p.getInt(PREF_MAX_BODY_KB)) * 1024;
        int capturePort = port;
        String captureToken = token;
        Job.create("Service Stream: updating JRE settings",
                monitor -> {
                    AgentInstaller.apply(capture, capturePort, captureToken, max);
                }).schedule();
    }

    static void info(String message) {
        ILog.of(Activator.class).log(new Status(Status.INFO, ID, "Service Stream: " + message));
    }

    static void warn(String message, Throwable error) {
        ILog.of(Activator.class).log(new Status(Status.WARNING, ID, "Service Stream: " + message, error));
    }

    @Override
    public void earlyStartup() {
        start();
        Snapshot.startIfRequested();
    }
}
