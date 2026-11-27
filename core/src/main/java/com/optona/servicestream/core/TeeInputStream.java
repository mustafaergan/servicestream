package com.optona.servicestream.core;

import java.io.IOException;
import java.io.InputStream;

/** Passes a response body through unchanged while copying it; reports once when the body ends or is closed. */
final class TeeInputStream extends InputStream {
    final InputStream source;
    private final Capture capture;
    private Runnable onEnd;

    TeeInputStream(InputStream source, Capture capture, Runnable onEnd) {
        this.source = source;
        this.capture = capture;
        this.onEnd = onEnd;
    }

    @Override
    public int read() throws IOException {
        int b;
        try {
            b = source.read();
        } catch (IOException e) {
            end();
            throw e;
        }
        if (b < 0) end();
        else capture.write(b);
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int n;
        try {
            n = source.read(buffer, offset, length);
        } catch (IOException e) {
            end();
            throw e;
        }
        if (n < 0) end();
        else capture.write(buffer, offset, n);
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        return source.skip(n);
    }

    @Override
    public int available() throws IOException {
        return source.available();
    }

    @Override
    public void close() throws IOException {
        try {
            source.close();
        } finally {
            end();
        }
    }

    private void end() {
        Runnable callback;
        synchronized (this) {
            callback = onEnd;
            onEnd = null;
        }
        if (callback != null) {
            try {
                callback.run();
            } catch (Throwable ignored) {
            }
        }
    }
}
