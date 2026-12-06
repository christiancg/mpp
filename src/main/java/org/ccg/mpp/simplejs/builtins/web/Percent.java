package org.ccg.mpp.simplejs.builtins.web;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.IntPredicate;

final class Percent {
    static final IntPredicate C0_CONTROL = c -> c < 0x20 || c > 0x7E;
    static final IntPredicate FRAGMENT = c -> C0_CONTROL.test(c) || c == ' ' || c == '"' || c == '<' || c == '>'
            || c == '`';
    static final IntPredicate QUERY = c -> C0_CONTROL.test(c) || c == ' ' || c == '"' || c == '#' || c == '<'
            || c == '>';
    static final IntPredicate SPECIAL_QUERY = c -> QUERY.test(c) || c == '\'';
    static final IntPredicate PATH = c -> QUERY.test(c) || c == '?' || c == '^' || c == '`' || c == '{' || c == '}';
    static final IntPredicate USERINFO = c -> PATH.test(c) || c == '/' || c == ':' || c == ';' || c == '=' || c == '@'
            || c >= '[' && c <= '^' || c == '|';
    static final IntPredicate COMPONENT = c -> USERINFO.test(c) || c == '$' || c == '%' || c == '&' || c == '+'
            || c == ',';
    static final IntPredicate FORM = c -> COMPONENT.test(c) || c == '!' || c == '\'' || c == '(' || c == ')'
            || c == '~';
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final int HEX_RADIX = 16;

    private Percent() {
    }

    static void encode(StringBuilder out, int codePoint, IntPredicate set) {
        if (!set.test(codePoint)) {
            out.appendCodePoint(codePoint);
            return;
        }
        for (final var b : new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8)) {
            out.append('%').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
    }

    static String encode(String text, IntPredicate set) {
        final var out = new StringBuilder(text.length());
        text.codePoints().forEach(c -> encode(out, c, set));
        return out.toString();
    }

    static String encodeForm(String text) {
        final var out = new StringBuilder(text.length());
        for (final var b : TextCodecs.utf8(text)) {
            final var c = b & 0xFF;
            if (c == ' ') {
                out.append('+');
            } else if (c < 0x80 && !FORM.test(c)) {
                out.append((char) c);
            } else {
                out.append('%').append(HEX[c >> 4]).append(HEX[c & 0xF]);
            }
        }
        return out.toString();
    }

    static byte[] decode(String text) {
        final var bytes = text.getBytes(StandardCharsets.UTF_8);
        final var out = new ByteArrayOutputStream(bytes.length);
        for (var i = 0; i < bytes.length; i++) {
            final var b = bytes[i];
            if (b == '%' && i + 2 < bytes.length && hex(bytes[i + 1]) >= 0 && hex(bytes[i + 2]) >= 0) {
                out.write(hex(bytes[i + 1]) * HEX_RADIX + hex(bytes[i + 2]));
                i += 2;
            } else {
                out.write(b);
            }
        }
        return out.toByteArray();
    }

    static String decodeForm(String text) {
        return new String(decode(text.replace('+', ' ')), StandardCharsets.UTF_8);
    }

    private static int hex(byte b) {
        return Character.digit(b, HEX_RADIX);
    }
}
