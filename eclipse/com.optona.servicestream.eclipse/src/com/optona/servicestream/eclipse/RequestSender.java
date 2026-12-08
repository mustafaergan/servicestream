package com.optona.servicestream.eclipse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Sends a request from the IDE, the way an API client would. Blocking: call it off the UI thread. */
final class RequestSender {
    private RequestSender() {}

    /** Headers the HTTP client sets itself, or that would change how the response has to be decoded. */
    private static final Set<String> SKIPPED = Set.of("connection", "content-length", "expect", "host", "upgrade",
            "transfer-encoding", "accept-encoding", "keep-alive", "http2-settings");

    static final class Result {
        int status;
        List<List<String>> headers = new ArrayList<>();
        byte[] body = new byte[0];
        long millis;
        String error;
        /** Headers the HTTP client refused to send (restricted or malformed names). */
        final List<String> skippedHeaders = new ArrayList<>();
    }

    static Result send(String method, String url, List<List<String>> headers, byte[] body) {
        Result result = new Result();
        long start = System.nanoTime();
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url.trim()))
                    .timeout(Duration.ofSeconds(120))
                    .method(method.trim().toUpperCase(Locale.ROOT), body == null || body.length == 0
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofByteArray(body));
            for (List<String> h : headers) {
                String name = h.get(0);
                // Recomputed by the client for the request actually sent; not worth reporting.
                if (name.startsWith(":") || SKIPPED.contains(name.toLowerCase(Locale.ROOT))) continue;
                try {
                    builder.header(name, h.get(1));
                } catch (IllegalArgumentException e) {
                    result.skippedHeaders.add(name);
                }
            }
            // Closed after each send: an open client keeps its selector thread alive until it is garbage collected.
            try (HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build()) {
                HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
                result.status = response.statusCode();
                result.body = response.body();
                for (Map.Entry<String, List<String>> e : response.headers().map().entrySet()) {
                    for (String value : e.getValue()) result.headers.add(List.of(e.getKey(), value));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result.error = "Cancelled";
        } catch (Exception e) {
            result.error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        result.millis = (System.nanoTime() - start) / 1_000_000;
        return result;
    }
}
