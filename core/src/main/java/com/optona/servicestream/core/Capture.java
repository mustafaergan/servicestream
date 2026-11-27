package com.optona.servicestream.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** A bounded copy of a request or response body. Bytes over the limit are counted but not kept. */
final class Capture {
    private final int limit;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
    private long total;
    private String note;

    Capture(int limit) {
        this.limit = limit;
    }

    synchronized void write(int b) {
        total++;
        if (bytes.size() < limit) bytes.write(b);
    }

    synchronized void write(byte[] buffer, int offset, int length) {
        if (length <= 0) return;
        total += length;
        int room = limit - bytes.size();
        if (room > 0) bytes.write(buffer, offset, Math.min(room, length));
    }

    /** Copies the remaining bytes without moving the position of {@code buffer}. */
    void write(ByteBuffer buffer) {
        ByteBuffer copy = buffer.duplicate();
        byte[] chunk = new byte[Math.min(copy.remaining(), 8192)];
        while (copy.hasRemaining()) {
            int n = Math.min(chunk.length, copy.remaining());
            copy.get(chunk, 0, n);
            write(chunk, 0, n);
        }
    }

    synchronized void set(byte[] content) {
        bytes.reset();
        total = 0;
        if (content != null) write(content, 0, content.length);
    }

    /** Explains a missing body, e.g. a one-shot stream that could not be copied. */
    synchronized void note(String text) {
        note = text;
    }

    synchronized String note() {
        return note;
    }

    synchronized byte[] bytes() {
        return bytes.toByteArray();
    }

    synchronized long total() {
        return total;
    }

    synchronized boolean isEmpty() {
        return total == 0;
    }
}
