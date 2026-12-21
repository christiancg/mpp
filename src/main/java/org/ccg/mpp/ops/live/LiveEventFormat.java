package org.ccg.mpp.ops.live;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.simplejs.host.LiveDecision;

public final class LiveEventFormat {
    public static final String ID_SEPARATOR = ".";
    private static final byte[] KEEP_ALIVE = ": keep-alive\n\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] DATA = "data: ".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] EVENT_END = "\n\n".getBytes(StandardCharsets.US_ASCII);

    private LiveEventFormat() {
    }

    public static byte[] retry(long millis) {
        return ("retry: " + millis + "\n\n").getBytes(StandardCharsets.US_ASCII);
    }

    public static byte[] keepAlive() {
        return KEEP_ALIVE.clone();
    }

    public static String idOf(String name, String hash) {
        return name + ID_SEPARATOR + hash;
    }

    public static byte[] event(String name, String hash, byte[] results) {
        final var out = new ByteArrayOutputStream(results.length + name.length() * 2 + hash.length() + 32);
        out.writeBytes(("id: " + idOf(name, hash) + "\n").getBytes(StandardCharsets.UTF_8));
        if (!LiveDecision.DEFAULT_EVENT.equals(name)) {
            out.writeBytes(("event: " + name + "\n").getBytes(StandardCharsets.UTF_8));
        }
        out.writeBytes(DATA);
        out.writeBytes(results);
        out.writeBytes(EVENT_END);
        return out.toByteArray();
    }

    public static byte[] end(String name, String reason) {
        return ("event: " + LiveDecision.END_EVENT + "\ndata: {\"name\":" + quoted(name) + ",\"reason\":"
                + quoted(reason) + "}\n\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String quoted(String text) {
        final var out = new StringBuilder(text.length() + 2).append('"');
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < ' ') {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
