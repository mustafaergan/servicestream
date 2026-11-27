package com.optona.servicestream.core;

import com.optona.servicestream.boot.Hooks;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;

/**
 * Code that Byte Buddy copies into the instrumented methods. It may only refer to {@link Hooks} and JDK types,
 * because it runs inside classes of arbitrary class loaders.
 */
public final class Advices {
    private Advices() {}

    /** Filter chain {@code doFilter} and servlet {@code service}: one incoming request. */
    public static final class Servlet {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.Argument(0) Object request, @Advice.Argument(1) Object response) {
            return Hooks.servletEnter(request, response);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token, @Advice.Argument(0) Object request,
                                @Advice.Argument(1) Object response, @Advice.Thrown Throwable thrown) {
            Hooks.servletExit(token, request, response, thrown);
        }
    }

    /** {@code ServletInputStream.read(byte[], int, int)}. */
    public static final class ReadRange {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return Hooks.ioEnter();
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.Argument(0) byte[] buffer,
                                @Advice.Argument(1) int offset, @Advice.Return int read) {
            Hooks.readExit(depth, buffer, offset, read);
        }
    }

    /** {@code ServletInputStream.read(byte[])}. */
    public static final class ReadArray {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return Hooks.ioEnter();
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.Argument(0) byte[] buffer, @Advice.Return int read) {
            Hooks.readExit(depth, buffer, 0, read);
        }
    }

    /** {@code ServletInputStream.read()}. */
    public static final class ReadByte {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return Hooks.ioEnter();
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.Return int value) {
            Hooks.readExit(depth, value);
        }
    }

    /** {@code ServletOutputStream.write(byte[], int, int)}. */
    public static final class WriteRange {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter(@Advice.Argument(0) byte[] buffer, @Advice.Argument(1) int offset,
                                @Advice.Argument(2) int length) {
            return Hooks.writeEnter(buffer, offset, length);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth) {
            Hooks.ioExit(depth);
        }
    }

    /** {@code ServletOutputStream.write(byte[])}. */
    public static final class WriteArray {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter(@Advice.Argument(0) byte[] buffer) {
            return Hooks.writeEnter(buffer, 0, buffer == null ? 0 : buffer.length);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth) {
            Hooks.ioExit(depth);
        }
    }

    /** {@code ServletOutputStream.write(int)}. */
    public static final class WriteByte {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter(@Advice.Argument(0) int value) {
            return Hooks.writeEnter(value);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth) {
            Hooks.ioExit(depth);
        }
    }

    /** {@code HttpURLConnection.connect()}: start of an outgoing call. */
    public static final class UrlConnect {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.This Object connection) {
            Hooks.urlConnectionStart(connection);
        }
    }

    /** {@code HttpURLConnection.getOutputStream()}: request body. */
    public static final class UrlOutput {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.This Object connection) {
            Hooks.urlConnectionStart(connection);
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object connection,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object stream) {
            stream = Hooks.urlConnectionOutput(connection, stream);
        }
    }

    /** {@code HttpURLConnection.getInputStream()}: response, or the failure. */
    public static final class UrlInput {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.This Object connection) {
            Hooks.urlConnectionStart(connection);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.This Object connection,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object stream,
                                @Advice.Thrown Throwable thrown) {
            stream = Hooks.urlConnectionInput(connection, stream, thrown);
        }
    }

    /** {@code HttpURLConnection.getErrorStream()}: body of a 4xx / 5xx response. */
    public static final class UrlError {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object connection,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object stream) {
            stream = Hooks.urlConnectionInput(connection, stream, null);
        }
    }

    /** {@code HttpURLConnection.disconnect()}. */
    public static final class UrlDisconnect {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.This Object connection) {
            Hooks.urlConnectionDisconnect(connection);
        }
    }

    /** {@code jdk.internal.net.http.HttpClientImpl.sendAsync}: every call of {@code java.net.http.HttpClient}. */
    public static final class JdkClient {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(
                @Advice.Argument(value = 0, readOnly = false, typing = Assigner.Typing.DYNAMIC) Object request,
                @Advice.Argument(value = 1, readOnly = false, typing = Assigner.Typing.DYNAMIC) Object bodyHandler) {
            Object[] result = Hooks.jdkClientEnter(request, bodyHandler);
            if (result == null) return null;
            request = result[1];
            bodyHandler = result[2];
            return result[0];
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token, @Advice.Return Object future, @Advice.Thrown Throwable thrown) {
            Hooks.jdkClientExit(token, future, thrown);
        }
    }

    /** Apache HttpClient {@code doExecute(HttpHost, request, HttpContext)}. */
    public static final class Apache {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.Argument(0) Object target, @Advice.Argument(1) Object request) {
            return Hooks.apacheEnter(target, request);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token, @Advice.Argument(1) Object request,
                                @Advice.Return Object response, @Advice.Thrown Throwable thrown) {
            Hooks.apacheExit(token, request, response, thrown);
        }
    }

    /** OkHttp {@code RealCall.getResponseWithInterceptorChain()}: synchronous and asynchronous calls. */
    public static final class OkHttp {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.This Object call) {
            return Hooks.okHttpEnter(call);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token, @Advice.This Object call,
                                @Advice.Return Object response, @Advice.Thrown Throwable thrown) {
            Hooks.okHttpExit(token, call, response, thrown);
        }
    }
}
