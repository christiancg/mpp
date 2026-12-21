package org.ccg.mpp.http;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record HttpResponse(int status, Map<String, List<String>> headers, byte[] body, boolean closes,
        HttpBody stream) {
    public static final String JSON = "application/json";
    public static final String PLAIN_TEXT = "text/plain; charset=utf-8";
    public static final String CONTENT_TYPE = "Content-Type";
    private static final byte[] NO_BODY = new byte[0];

    public HttpResponse {
        final var copy = new LinkedHashMap<String, List<String>>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        headers = Collections.unmodifiableMap(copy);
        body = body == null ? NO_BODY : body;
    }

    public HttpResponse(int status, Map<String, String> headers, byte[] body, boolean closes) {
        this(status, singleValued(headers), body, closes, null);
    }

    public static HttpResponse streamed(int status, Map<String, String> headers, HttpBody stream) {
        return new HttpResponse(status, singleValued(headers), NO_BODY, false, stream);
    }

    public static HttpResponse streamedUntilClosed(int status, Map<String, List<String>> headers,
            OpenEndedBody stream) {
        return new HttpResponse(status, headers, NO_BODY, true, stream);
    }

    private static Map<String, List<String>> singleValued(Map<String, String> headers) {
        final var lists = new LinkedHashMap<String, List<String>>();
        headers.forEach((name, value) -> lists.put(name, List.of(value)));
        return lists;
    }

    public String header(String name) {
        for (final var header : headers.entrySet()) {
            if (header.getKey().equalsIgnoreCase(name)) {
                return header.getValue().getFirst();
            }
        }
        return null;
    }

    public long contentLength() {
        return stream == null ? body.length : stream.length();
    }

    public static HttpResponse error(int status, String reason) {
        final var json = "{\"error\":\"" + escaped(reason) + "\"}";
        return new HttpResponse(status, Map.of(CONTENT_TYPE, JSON), json.getBytes(StandardCharsets.UTF_8), false);
    }

    public HttpResponse withHeader(String name, String value) {
        final var copy = new LinkedHashMap<>(headers);
        copy.put(name, List.of(value));
        return new HttpResponse(status, copy, body, closes, stream);
    }

    public HttpResponse closing() {
        return closes ? this : new HttpResponse(status, headers, body, true, stream);
    }

    public boolean hasNoBody() {
        return status < 200 || status == 204 || status == 304;
    }

    private static String escaped(String reason) {
        final var out = new StringBuilder(reason.length());
        for (var i = 0; i < reason.length(); i++) {
            final var c = reason.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c >= ' ') {
                out.append(c);
            }
        }
        return out.toString();
    }
}
