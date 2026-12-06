package org.ccg.mpp.simplejs.builtins.web;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class FormDataState {
    record Entry(String name, String text, BlobState file) {
    }

    public record Encoded(byte[] body, String contentType) {
    }

    private static final int HEAD_CAPACITY = 256;

    final List<Entry> entries = new ArrayList<>();

    public Encoded multipart() {
        final var random = new byte[12];
        ThreadLocalRandom.current().nextBytes(random);
        final var boundary = "----MPPFormBoundary" + HexFormat.of().formatHex(random);
        final var out = new ByteArrayOutputStream();
        for (final var entry : entries) {
            final var head = new StringBuilder(HEAD_CAPACITY).append("--").append(boundary).append("\r\n")
                    .append("Content-Disposition: form-data; name=\"").append(escape(lines(entry.name()))).append('"');
            if (entry.file() != null) {
                head.append("; filename=\"").append(escape(entry.file().fileName())).append("\"\r\nContent-Type: ")
                        .append(entry.file().type.isEmpty() ? "application/octet-stream" : entry.file().type);
            }
            head.append("\r\n\r\n");
            out.writeBytes(head.toString().getBytes(StandardCharsets.UTF_8));
            out.writeBytes(entry.file() != null ? entry.file().bytes : TextCodecs.utf8(lines(entry.text())));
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
