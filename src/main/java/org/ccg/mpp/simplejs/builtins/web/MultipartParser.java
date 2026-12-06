package org.ccg.mpp.simplejs.builtins.web;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;

final class MultipartParser {
    private static final Pattern BOUNDARY = Pattern.compile("(?i)boundary=(?:\"([^\"]+)\"|([^;\\s]+))");
    private static final Pattern NAME = Pattern.compile("(?i);\\s*name=\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern FILENAME = Pattern.compile("(?i);\\s*filename=\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final byte[] CRLF = {'\r', '\n'};
    private static final byte[] HEAD_END = {'\r', '\n', '\r', '\n'};

    private MultipartParser() {
    }

    static String boundary(String contentType) {
        final var matcher = BOUNDARY.matcher(contentType);
        return matcher.find() ? (matcher.group(1) != null ? matcher.group(1) : matcher.group(2)) : null;
    }

    static FormDataState parse(byte[] body, String boundary) {
        final var form = new FormDataState();
        final var delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        final var separator = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        var position = indexOf(body, delimiter, 0);
        if (position < 0) {
            throw invalid();
        }
        position += delimiter.length;
        while (true) {
            if (startsWith(body, position, new byte[]{'-', '-'})) {
                return form;
            }
            if (!startsWith(body, position, CRLF)) {
                throw invalid();
            }
            final var headStart = position + CRLF.length;
            final var headEnd = indexOf(body, HEAD_END, headStart);
            if (headEnd < 0) {
                throw invalid();
            }
            final var contentStart = headEnd + HEAD_END.length;
            final var next = indexOf(body, separator, contentStart);
            if (next < 0) {
                throw invalid();
            }
            add(form, new String(body, headStart, headEnd - headStart, StandardCharsets.UTF_8),
                    Arrays.copyOfRange(body, contentStart, next));
            position = next + separator.length;
        }
    }

    private static void add(FormDataState form, String head, byte[] content) {
        String disposition = null;
        var type = "";
        for (final var line : head.split("\r\n")) {
            final var colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            final var name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            final var value = line.substring(colon + 1).trim();
            if ("content-disposition".equals(name)) {
                disposition = value;
            } else if ("content-type".equals(name)) {
                type = value;
            }
        }
        if (disposition == null || !disposition.toLowerCase(Locale.ROOT).startsWith("form-data")) {
            throw invalid();
        }
        final var nameMatch = NAME.matcher(disposition);
        if (!nameMatch.find()) {
            throw invalid();
        }
        final var fieldName = unescape(nameMatch.group(1));
        final var fileMatch = FILENAME.matcher(disposition);
        if (fileMatch.find()) {
            form.entries.add(new FormDataState.Entry(fieldName, null,
                    new BlobState(content, BlobClass.normalizedType(type.isEmpty() ? "application/octet-stream" : type),
                            unescape(fileMatch.group(1)), System.currentTimeMillis())));
        } else {
            form.entries.add(new FormDataState.Entry(fieldName, new String(content, StandardCharsets.UTF_8), null));
        }
    }

    private static String unescape(String value) {
        return value.replace("%22", "\"").replace("%0D", "\r").replace("%0A", "\n").replace("\\\"", "\"");
    }

    private static boolean startsWith(byte[] body, int at, byte[] prefix) {
        if (at + prefix.length > body.length) {
            return false;
        }
        for (var i = 0; i < prefix.length; i++) {
            if (body[at + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] body, byte[] needle, int from) {
        for (var i = from; i <= body.length - needle.length; i++) {
            if (startsWith(body, i, needle)) {
                return i;
            }
        }
        return -1;
    }

    private static TypeErrorException invalid() {
        return new TypeErrorException("Could not parse content as FormData.");
    }
}
