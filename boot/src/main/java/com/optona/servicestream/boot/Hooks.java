package com.optona.servicestream.boot;

/**
 * The only class the instrumented code calls. It is appended to the bootstrap class path so that every
 * class loader (JDK classes, application servers, OSGi bundles) can see it. It holds no logic: everything is
 * forwarded to the {@link Handler} installed by the agent core, and nothing thrown there reaches the application.
 */
public final class Hooks {
    private Hooks() {}

    /** Implemented by the agent core. Arguments are untyped on purpose: no library is on the bootstrap path. */
    public interface Handler {
        Object servletEnter(Object request, Object response);

        void servletExit(Object token, Object request, Object response, Throwable thrown);

        /** {@code buffer == null}: a single byte, passed in {@code offset}. */
        void servletRead(byte[] buffer, int offset, int length);

        void servletWrite(byte[] buffer, int offset, int length);

        void urlConnectionStart(Object connection);

        Object urlConnectionOutput(Object connection, Object stream);

        Object urlConnectionInput(Object connection, Object stream, Throwable thrown);

        void urlConnectionDisconnect(Object connection);

        /** Returns {@code {token, request, bodyHandler}}; request and body handler may be replaced by wrappers. */
        Object[] jdkClientEnter(Object request, Object bodyHandler);

        void jdkClientExit(Object token, Object future, Throwable thrown);

        Object apacheEnter(Object target, Object request);

        void apacheExit(Object token, Object request, Object response, Throwable thrown);

        Object okHttpEnter(Object call);

        void okHttpExit(Object token, Object call, Object response, Throwable thrown);
    }

    public static volatile Handler handler;

    private static final int BUSY = 0;
    private static final int IO_DEPTH = 1;

    private static final ThreadLocal<int[]> STATE = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[2];
        }
    };

    /**
     * Runs {@code action} with the hooks switched off on this thread. The core uses it for its own calls into
     * instrumented classes, so they are not reported as traffic.
     */
    public static void quietly(Runnable action) {
        int[] state = STATE.get();
        state[BUSY]++;
        try {
            action.run();
        } finally {
            state[BUSY]--;
        }
    }

    // ---- incoming: servlet ----

    public static Object servletEnter(Object request, Object response) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return null;
        state[BUSY]++;
        try {
            return h.servletEnter(request, response);
        } catch (Throwable ignored) {
            return null;
        } finally {
            state[BUSY]--;
        }
    }

    public static void servletExit(Object token, Object request, Object response, Throwable thrown) {
        Handler h = handler;
        if (h == null || token == null) return;
        int[] state = STATE.get();
        state[BUSY]++;
        try {
            h.servletExit(token, request, response, thrown);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    /** Nested stream calls (read(byte[]) calling read()) are reported once, by the outermost call. */
    public static int ioEnter() {
        return STATE.get()[IO_DEPTH]++;
    }

    public static void readExit(int depth, byte[] buffer, int offset, int read) {
        int[] state = STATE.get();
        state[IO_DEPTH] = depth;
        Handler h = handler;
        if (depth != 0 || read <= 0 || h == null || state[BUSY] > 0 || buffer == null) return;
        state[BUSY]++;
        try {
            h.servletRead(buffer, offset, read);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    public static void readExit(int depth, int value) {
        int[] state = STATE.get();
        state[IO_DEPTH] = depth;
        Handler h = handler;
        if (depth != 0 || value < 0 || h == null || state[BUSY] > 0) return;
        state[BUSY]++;
        try {
            h.servletRead(null, value, 1);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    public static int writeEnter(byte[] buffer, int offset, int length) {
        int[] state = STATE.get();
        int depth = state[IO_DEPTH]++;
        Handler h = handler;
        if (depth != 0 || length <= 0 || h == null || state[BUSY] > 0 || buffer == null) return depth;
        state[BUSY]++;
        try {
            h.servletWrite(buffer, offset, length);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
        return depth;
    }

    public static int writeEnter(int value) {
        int[] state = STATE.get();
        int depth = state[IO_DEPTH]++;
        Handler h = handler;
        if (depth != 0 || h == null || state[BUSY] > 0) return depth;
        state[BUSY]++;
        try {
            h.servletWrite(null, value, 1);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
        return depth;
    }

    public static void ioExit(int depth) {
        STATE.get()[IO_DEPTH] = depth;
    }

    // ---- outgoing: java.net.HttpURLConnection ----

    public static void urlConnectionStart(Object connection) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return;
        state[BUSY]++;
        try {
            h.urlConnectionStart(connection);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    public static Object urlConnectionOutput(Object connection, Object stream) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || stream == null || state[BUSY] > 0) return stream;
        state[BUSY]++;
        try {
            Object wrapped = h.urlConnectionOutput(connection, stream);
            return wrapped == null ? stream : wrapped;
        } catch (Throwable ignored) {
            return stream;
        } finally {
            state[BUSY]--;
        }
    }

    public static Object urlConnectionInput(Object connection, Object stream, Throwable thrown) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return stream;
        state[BUSY]++;
        try {
            Object wrapped = h.urlConnectionInput(connection, stream, thrown);
            return wrapped == null ? stream : wrapped;
        } catch (Throwable ignored) {
            return stream;
        } finally {
            state[BUSY]--;
        }
    }

    public static void urlConnectionDisconnect(Object connection) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return;
        state[BUSY]++;
        try {
            h.urlConnectionDisconnect(connection);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    // ---- outgoing: java.net.http.HttpClient ----

    public static Object[] jdkClientEnter(Object request, Object bodyHandler) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return null;
        state[BUSY]++;
        try {
            return h.jdkClientEnter(request, bodyHandler);
        } catch (Throwable ignored) {
            return null;
        } finally {
            state[BUSY]--;
        }
    }

    public static void jdkClientExit(Object token, Object future, Throwable thrown) {
        Handler h = handler;
        if (h == null || token == null) return;
        int[] state = STATE.get();
        state[BUSY]++;
        try {
            h.jdkClientExit(token, future, thrown);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    // ---- outgoing: Apache HttpClient 4 and 5 ----

    public static Object apacheEnter(Object target, Object request) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return null;
        state[BUSY]++;
        try {
            return h.apacheEnter(target, request);
        } catch (Throwable ignored) {
            return null;
        } finally {
            state[BUSY]--;
        }
    }

    public static void apacheExit(Object token, Object request, Object response, Throwable thrown) {
        Handler h = handler;
        if (h == null || token == null) return;
        int[] state = STATE.get();
        state[BUSY]++;
        try {
            h.apacheExit(token, request, response, thrown);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }

    // ---- outgoing: OkHttp ----

    public static Object okHttpEnter(Object call) {
        Handler h = handler;
        int[] state = STATE.get();
        if (h == null || state[BUSY] > 0) return null;
        state[BUSY]++;
        try {
            return h.okHttpEnter(call);
        } catch (Throwable ignored) {
            return null;
        } finally {
            state[BUSY]--;
        }
    }

    public static void okHttpExit(Object token, Object call, Object response, Throwable thrown) {
        Handler h = handler;
        if (h == null || token == null) return;
        int[] state = STATE.get();
        state[BUSY]++;
        try {
            h.okHttpExit(token, call, response, thrown);
        } catch (Throwable ignored) {
        } finally {
            state[BUSY]--;
        }
    }
}
