package org.ccg.mpp.client.mcp;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.client.Connection;

final class HttpExchange {
    static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    static final int MAX_HEAD_BYTES = 64 * 1024;
    static final int READ_TIMEOUT_MS = 310_000;
    private static final String CRLF = "\r\n";
    private static final String HEAD = "HEAD";

    record Target(String host, int port, boolean tls, boolean insecure) {
        String authority() {
            return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        }

        String baseUrl() {
            return (tls ? "https" : "http") + "://" + authority();
        }
    }

    record Request(String method, String target, Map<String, String> headers, byte[] body) {
    }

    record Response(int status, String reason, Map<String, String> headers, byte[] body) {
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    private HttpExchange() {
    }

    static Response send(Target target, Request request) throws IOException {
        try (var socket = Connection.openSocket(target.host(), target.port(), target.tls(), target.insecure())) {
            socket.setSoTimeout(READ_TIMEOUT_MS);
            final var out = socket.getOutputStream();
            out.write(head(target, request).getBytes(StandardCharsets.ISO_8859_1));
            out.write(request.body());
            out.flush();
            return read(new BufferedInputStream(socket.getInputStream()), request.method());
        }
    }

    static String head(Target target, Request request) {
        final var head = new StringBuilder(256 + request.target().length());
        head.append(request.method()).append(' ').append(request.target()).append(" HTTP/1.1").append(CRLF);
        var hasHost = false;
        for (final var header : request.headers().entrySet()) {
            hasHost |= header.getKey().equalsIgnoreCase("host");
            head.append(header.getKey()).append(": ").append(header.getValue()).append(CRLF);
        }
        if (!hasHost) {
            head.append("Host: ").append(target.authority()).append(CRLF);
        }
        if (request.body().length > 0) {
            head.append("Content-Length: ").append(request.body().length).append(CRLF);
        }
        return head.append("Connection: close").append(CRLF).append(CRLF).toString();
    }

    static Response read(InputStream in, String method) throws IOException {
        final var budget = new int[]{MAX_HEAD_BYTES};
        final var statusLine = line(in, budget);
        final var parts = statusLine.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            throw new IOException("the server did not answer with an HTTP status line: " + statusLine);
        }
        final int status;
        try {
            status = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IOException("the server answered an invalid status: " + statusLine, e);
        }
        final var headers = headers(in, budget);
        final var reason = parts.length > 2 ? parts[2] : "";
        if (HEAD.equals(method) || status < 200 || status == 204 || status == 304) {
            return new Response(status, reason, headers, new byte[0]);
        }
        return new Response(status, reason, headers, body(in, headers.get("content-length")));
    }

    private static Map<String, String> headers(InputStream in, int[] budget) throws IOException {
        final var headers = new LinkedHashMap<String, String>();
        for (var line = line(in, budget); !line.isEmpty(); line = line(in, budget)) {
            final var colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IOException("the server answered a malformed header line: " + line);
            }
            final var name = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            final var value = line.substring(colon + 1).strip();
            headers.merge(name, value, (first, second) -> first + ", " + second);
        }
        return headers;
    }

    private static byte[] body(InputStream in, String contentLength) throws IOException {
        if (contentLength == null) {
            final var all = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (all.length > MAX_RESPONSE_BYTES) {
                throw tooLarge();
            }
            return all;
        }
        final long length;
        try {
            length = Long.parseLong(contentLength);
        } catch (NumberFormatException e) {
            throw new IOException("the server answered an invalid Content-Length: " + contentLength, e);
        }
        if (length < 0) {
            throw new IOException("the server answered an invalid Content-Length: " + contentLength);
        }
        if (length > MAX_RESPONSE_BYTES) {
            throw tooLarge();
        }
        final var body = in.readNBytes((int) length);
        if (body.length < length) {
            throw new IOException("the connection closed after " + body.length + " of " + length + " body bytes");
        }
        return body;
    }

    private static IOException tooLarge() {
        return new IOException("the response body is over " + MAX_RESPONSE_BYTES + " bytes");
    }

    private static String line(InputStream in, int[] budget) throws IOException {
        final var line = new ByteArrayOutputStream();
        while (true) {
            final var next = in.read();
            if (next < 0) {
                throw new IOException("the connection closed before the response head ended");
            }
            if (--budget[0] < 0) {
                throw new IOException("the response head is over " + MAX_HEAD_BYTES + " bytes");
            }
            if (next == '\n') {
                final var text = line.toString(StandardCharsets.ISO_8859_1);
                return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
            }
            line.write(next);
        }
    }
}
