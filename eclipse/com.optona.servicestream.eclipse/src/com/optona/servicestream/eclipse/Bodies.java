package com.optona.servicestream.eclipse;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;

/** Display helpers: decoding and pretty printing of bodies, header text, sizes, cURL. */
final class Bodies {
    private Bodies() {}

    /** Text of a body for display; JSON and XML (SOAP) are indented when {@code pretty}. */
    static String text(byte[] body, String contentType, boolean pretty) {
        if (body == null || body.length == 0) return "";
        body = decoded(body); // compressed responses are shown as text, not as the bytes on the wire
        if (isBinary(body, contentType)) return "(binary content, " + body.length + " bytes)";
        String text = new String(body, Exchange.charset(contentType));
        if (!pretty) return text;
        String trimmed = text.trim();
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        try {
            if (type.contains("json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
                Object json = MiniJson.parse(trimmed);
                if (json instanceof Map || json instanceof List) return MiniJson.write(json, true);
            } else if (type.contains("xml") || trimmed.startsWith("<?xml") || trimmed.startsWith("<soap")
                    || trimmed.startsWith("<S:") || trimmed.startsWith("<env:")) {
                return indentXml(trimmed);
            }
        } catch (Exception e) {
            // Not well-formed: show it as it is.
        }
        return text;
    }

    /** True when the bytes are a gzip stream (Content-Encoding: gzip, or a body compressed by the application). */
    static boolean isGzip(byte[] body) {
        return body != null && body.length > 2 && (body[0] & 0xFF) == 0x1F && (body[1] & 0xFF) == 0x8B;
    }

    /**
     * The body as the application meant it: gzip and zlib (deflate) streams are decompressed, anything else is
     * returned as it is. A stream cut off at the capture limit gives the part that could be read.
     */
    static byte[] decoded(byte[] body) {
        if (body == null || body.length < 3) return body;
        boolean zlib = (body[0] & 0x0F) == 8 && (((body[0] & 0xFF) << 8) | (body[1] & 0xFF)) % 31 == 0;
        if (!isGzip(body) && !zlib) return body;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = isGzip(body)
                ? new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(body))
                : new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(body))) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        } catch (java.io.IOException | RuntimeException e) {
            // truncated or not really compressed: keep what was read
        }
        return out.size() > 0 ? out.toByteArray() : body;
    }

    static byte[] gzip(byte[] body) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(out)) {
            gz.write(body);
        } catch (java.io.IOException e) {
            return body;
        }
        return out.toByteArray();
    }

    static boolean isBinary(byte[] body, String contentType) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.startsWith("text/") || type.contains("json") || type.contains("xml") || type.contains("x-www-form-urlencoded")) {
            return false;
        }
        int limit = Math.min(body.length, 2048);
        for (int i = 0; i < limit; i++) {
            int b = body[i];
            if (b == 0 || (b > 0 && b < 9)) return true;
        }
        return false;
    }

    static String headers(List<String[]> headers) {
        StringBuilder sb = new StringBuilder();
        for (String[] h : headers) sb.append(h[0]).append(": ").append(h[1]).append('\n');
        return sb.toString();
    }

    static List<String[]> pairs(List<List<String>> headers) {
        List<String[]> out = new ArrayList<>();
        for (List<String> h : headers) {
            if (h.size() == 2) out.add(new String[] {h.get(0), h.get(1)});
        }
        return out;
    }

    /** Parses "Name: value" lines; blank lines and lines without a colon are ignored. */
    static List<List<String>> parseHeaders(String text) {
        List<List<String>> headers = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            int colon = line.indexOf(':', 1);
            if (colon < 1) continue;
            String name = line.substring(0, colon).trim();
            if (!name.isEmpty()) headers.add(List.of(name, line.substring(colon + 1).trim()));
        }
        return headers;
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** A cURL command for the request, quoted for a POSIX shell. */
    static String curl(String method, String url, List<List<String>> headers, String body) {
        StringBuilder sb = new StringBuilder("curl -X ").append(method).append(' ').append(quote(url));
        for (List<String> h : headers) {
            String name = h.get(0).toLowerCase(Locale.ROOT);
            if (name.equals("content-length") || name.equals("host") || name.equals("connection")) continue;
            sb.append(" \\\n  -H ").append(quote(h.get(0) + ": " + h.get(1)));
        }
        if (body != null && !body.isEmpty()) sb.append(" \\\n  --data-raw ").append(quote(body));
        return sb.toString();
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String indentXml(String xml) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Transformer transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, xml.startsWith("<?xml") ? "no" : "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));
        // The JDK serializer leaves the root element on the same line as the XML declaration.
        return out.toString().replace("\r\n", "\n").replaceFirst("^(<\\?xml[^>]*\\?>)\\s*<", "$1\n<");
    }
}
