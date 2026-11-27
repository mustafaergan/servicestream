package com.optona.servicestream.core;

final class Log {
    private Log() {}

    static volatile boolean debug;

    static void info(String message) {
        System.err.println("[ServiceStream] " + message);
    }

    static void debug(String message, Throwable t) {
        if (debug) System.err.println("[ServiceStream] " + message + (t == null ? "" : ": " + t));
    }
}
