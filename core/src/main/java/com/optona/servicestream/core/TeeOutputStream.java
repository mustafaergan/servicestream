package com.optona.servicestream.core;

import java.io.IOException;
import java.io.OutputStream;

/** Passes a body through unchanged while copying it. With a {@code null} target it only collects. */
final class TeeOutputStream extends OutputStream {
    final OutputStream target;
    private final Capture capture;

    TeeOutputStream(OutputStream target, Capture capture) {
        this.target = target;
        this.capture = capture;
    }

    @Override
    public void write(int b) throws IOException {
        if (target != null) target.write(b);
        capture.write(b);
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        if (target != null) target.write(buffer, offset, length);
        capture.write(buffer, offset, length);
    }

    @Override
    public void flush() throws IOException {
        if (target != null) target.flush();
    }

    @Override
    public void close() throws IOException {
        if (target != null) target.close();
    }
}
