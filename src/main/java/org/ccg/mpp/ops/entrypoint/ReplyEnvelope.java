package org.ccg.mpp.ops.entrypoint;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBytes;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.http.HttpBody;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.MediaTypes;
import org.ccg.mpp.ioc.IocContainer;

public record ReplyEnvelope(int status, Map<String, List<String>> headers, JsonBaseElement body, HttpBody stream) {
    public static final String STATUS = "status";
    public static final String HEADERS = "headers";
    public static final String BODY = "body";
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final int INTERNAL_ERROR = 500;
    private static final Set<String> SERVER_OWNED_HEADERS = Set.of("content-length", "transfer-encoding", "connection",
            "keep-alive");
    private static final Set<String> REPRESENTATION_HEADERS = Set.of("content-type", "content-range",
            "content-encoding", "etag", "last-modified", "accept-ranges");
    private static final boolean[] TOKEN_CHARS = tokenChars();
    private static final int MAX_QUOTED_NAME_CHARS = 64;

    public ReplyEnvelope {
        final var copy = new LinkedHashMap<String, List<String>>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        headers = Collections.unmodifiableMap(copy);
        body = body == null ? JsonNull.INSTANCE : body;
    }

    public ReplyEnvelope(int status, Map<String, List<String>> headers, JsonBaseElement body) {
        this(status, headers, body, null);
    }

    public static ReplyEnvelope served(HttpResponse response) {
        if (response.stream() != null) {
            return new ReplyEnvelope(response.status(), response.headers(), JsonNull.INSTANCE, response.stream());
        }
        final var headers = new LinkedHashMap<>(response.headers());
        headers.keySet().removeIf(HttpResponse.CONTENT_TYPE::equalsIgnoreCase);
        final var body = EntrypointArgs.bodyOf(response.header(HttpResponse.CONTENT_TYPE), response.body());
        return new ReplyEnvelope(response.status(), headers, body);
    }

    private static boolean[] tokenChars() {
        final var allowed = new boolean[128];
        for (var c = '0'; c <= '9'; c++) {
            allowed[c] = true;
        }
        for (var c = 'a'; c <= 'z'; c++) {
            allowed[c] = true;
            allowed[Character.toUpperCase(c)] = true;
        }
        for (final var c : "!#$%&'*+-.^_`|~".toCharArray()) {
            allowed[c] = true;
        }
        return allowed;
    }

    public static ReplyEnvelope failure(String runId) {
        final var json = new JsonObject();
        json.addProperty("error", "Internal Server Error");
        if (runId != null) {
            json.addProperty("runId", runId);
        }
        return new ReplyEnvelope(INTERNAL_ERROR, Map.of(), json);
    }

    public static ReplyEnvelope of(int status, JsonObject headers, JsonBaseElement body)
            throws InvalidEnvelopeException {
        final var merged = new LinkedHashMap<String, List<String>>();
        if (headers != null) {
            mergeHeaders(merged, headers, false);
        }
        return new ReplyEnvelope(status, merged, body);
    }

    public ReplyEnvelope withChanges(JsonObject changes) throws InvalidEnvelopeException {
        final var merged = new LinkedHashMap<>(headers);
        final var replacesStream = Objects.nonNull(stream) && changes.has(BODY);
        if (replacesStream) {
            merged.keySet().removeIf(name -> REPRESENTATION_HEADERS.contains(name.toLowerCase(Locale.ROOT)));
        }
        final var declared = changes.get(HEADERS);
        if (declared != null && !declared.isJsonNull()) {
            if (!declared.isJsonObject()) {
                throw new InvalidEnvelopeException("'headers' must be an object");
            }
            mergeHeaders(merged, declared.asJsonObject(), true);
        }
        final var newStatus = changes.has(STATUS) ? (int) changes.get(STATUS).asJsonNumber().doubleValue() : status;
        final var newBody = changes.has(BODY) ? changes.get(BODY) : body;
        return new ReplyEnvelope(newStatus, merged, newBody, replacesStream ? null : stream);
    }

    private static void mergeHeaders(Map<String, List<String>> target, JsonObject declared, boolean nullRemoves)
            throws InvalidEnvelopeException {
        for (final var header : declared.entrySet()) {
            final var name = header.getKey();
            if (!isToken(name)) {
                throw new InvalidEnvelopeException("the header name '" + quoted(name) + "' is not an HTTP token");
            }
            if (SERVER_OWNED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            target.keySet().removeIf(name::equalsIgnoreCase);
            final var value = header.getValue();
            if (nullRemoves && value.isJsonNull()) {
                continue;
            }
            target.put(name, headerValues(name, value));
        }
    }

    private static List<String> headerValues(String name, JsonBaseElement value) throws InvalidEnvelopeException {
        if (!value.isJsonArray()) {
            return List.of(headerText(name, value));
        }
        final var items = value.asJsonArray();
        if (items.isEmpty()) {
            throw new InvalidEnvelopeException("the header '" + quoted(name) + "' is an empty array");
        }
        final var values = new ArrayList<String>(items.size());
        for (final var item : items) {
            values.add(headerText(name, item));
        }
        return values;
    }

    private static String headerText(String name, JsonBaseElement value) throws InvalidEnvelopeException {
        final String text;
        if (value.isJsonString()) {
            text = value.asJsonString().getValue();
        } else if (value.isJsonNumber() || value.isJsonBoolean()) {
            text = eJson.toJson(value);
        } else {
            throw new InvalidEnvelopeException("the header '" + quoted(name) + "' must be a string, number or boolean");
        }
        if (!isFieldValue(text)) {
            throw new InvalidEnvelopeException(
                    "the header '" + quoted(name) + "' holds a control or non-Latin-1 character");
        }
        return text;
    }

    public JsonObject toArgs() {
        final var json = new JsonObject();
        json.add(STATUS, new JsonNumber(status));
        final var headerObject = new JsonObject();
        headers.forEach((name, values) -> headerObject.add(name.toLowerCase(Locale.ROOT), argOf(values)));
        json.add(HEADERS, headerObject);
        json.add(BODY, Objects.isNull(stream) ? body : JsonNull.INSTANCE);
        return json;
    }

    private static JsonBaseElement argOf(List<String> values) {
        if (values.size() == 1) {
            return new JsonString(values.getFirst());
        }
        final var array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    public HttpResponse toHttpResponse() {
        final var responseHeaders = new LinkedHashMap<>(headers);
        if (Objects.nonNull(stream) || body.isJsonNull()) {
            return new HttpResponse(status, responseHeaders, null, false, stream);
        }
        final byte[] bytes;
        final String contentType;
        if (body instanceof JsonBytes raw) {
            bytes = raw.bytes();
            contentType = MediaTypes.OCTET_STREAM;
        } else if (body.isJsonString()) {
            bytes = body.asJsonString().getValue().getBytes(StandardCharsets.UTF_8);
            contentType = HttpResponse.PLAIN_TEXT;
        } else {
            bytes = eJson.toJson(body).getBytes(StandardCharsets.UTF_8);
            contentType = HttpResponse.JSON;
        }
        if (responseHeaders.keySet().stream().noneMatch(HttpResponse.CONTENT_TYPE::equalsIgnoreCase)) {
            responseHeaders.put(HttpResponse.CONTENT_TYPE, List.of(contentType));
        }
        return new HttpResponse(status, responseHeaders, bytes, false, null);
    }

    private static String quoted(String name) {
        return name.length() <= MAX_QUOTED_NAME_CHARS ? name : name.substring(0, MAX_QUOTED_NAME_CHARS) + "…";
    }

    private static boolean isToken(String name) {
        if (name.isEmpty()) {
            return false;
        }
        for (var i = 0; i < name.length(); i++) {
            final var c = name.charAt(i);
            if (c >= TOKEN_CHARS.length || !TOKEN_CHARS[c]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFieldValue(String text) {
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (c > 0xFF || c == 0x7F || c < ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }
}
