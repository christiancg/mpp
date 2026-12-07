package org.ccg.mpp.simplejs.builtins.web;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

public final class FormDataState {
    record Entry(String name, String text, BlobState file) {
    }

    public record Encoded(byte[] body, String contentType) {
    }

    private static final int HEAD_CAPACITY = 256;

    private final List<Entry> entries = new ArrayList<>();

    void append(Entry entry) {
        entries.add(entry);
    }

    void set(Entry replacement) {
        final var index = indexOf(replacement.name());
        entries.removeIf(entry -> entry.name().equals(replacement.name()));
        entries.add(index < 0 ? entries.size() : Math.min(index, entries.size()), replacement);
    }

    void delete(String name) {
        entries.removeIf(entry -> entry.name().equals(name));
    }

    Optional<Entry> first(String name) {
        return entries.stream().filter(entry -> entry.name().equals(name)).findFirst();
    }

    List<Entry> all(String name) {
        return entries.stream().filter(entry -> entry.name().equals(name)).toList();
    }

    boolean has(String name) {
        return entries.stream().anyMatch(entry -> entry.name().equals(name));
    }

    int size() {
        return entries.size();
    }

    Entry entryAt(int index) {
        return entries.get(index);
    }

    private int indexOf(String name) {
        for (var i = 0; i < entries.size(); i++) {
            if (entries.get(i).name().equals(name)) {
                return i;
            }
        }
        return -1;
    }

    public Encoded multipart() {
        final var random = new byte[12];
        ThreadLocalRandom.current().nextBytes(random);
        final var boundary = "----MPPFormBoundary" + HexFormat.of().formatHex(random);
        final var out = new ByteArrayOutputStream();
        for (final var entry : entries) {
            final var head = new StringBuilder(HEAD_CAPACITY).append("--").append(boundary).append("\r\n")
                    .append("Content-Disposition: form-data; name=\"").append(escape(lines(entry.name()))).append('"');
            if (entry.file() != null) {
                head.append("; filename=\"").append(escape(entry.file().name())).append("\"\r\nContent-Type: ")
                        .append(entry.file().type().isEmpty() ? "application/octet-stream" : entry.file().type());
            }
            head.append("\r\n\r\n");
            out.writeBytes(head.toString().getBytes(StandardCharsets.UTF_8));
            out.writeBytes(entry.file() != null ? entry.file().bytes() : TextCodecs.utf8(lines(entry.text())));
            out.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        out.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return new Encoded(out.toByteArray(), "multipart/form-data; boundary=" + boundary);
    }

    private static String lines(String text) {
        return text.replaceAll("\r\n|\r|\n", "\r\n");
    }

    private static String escape(String text) {
        return text.replace("\n", "%0A").replace("\r", "%0D").replace("\"", "%22");
    }
}
