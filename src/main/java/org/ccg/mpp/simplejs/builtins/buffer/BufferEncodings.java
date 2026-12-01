package org.ccg.mpp.simplejs.builtins.buffer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

public final class BufferEncodings {
    public static final String UTF8 = "utf8";
    public static final String BASE64 = "base64";
    public static final String BASE64URL = "base64url";
    public static final String HEX = "hex";
    public static final String LATIN1 = "latin1";
    public static final String ASCII = "ascii";
    public static final String UTF16LE = "utf16le";
    private static final Map<String, String> ALIASES = Map.ofEntries(Map.entry(UTF8, UTF8), Map.entry("utf-8", UTF8),
            Map.entry(BASE64, BASE64), Map.entry(BASE64URL, BASE64URL), Map.entry(HEX, HEX), Map.entry(LATIN1, LATIN1),
            Map.entry("binary", LATIN1), Map.entry(ASCII, ASCII), Map.entry(UTF16LE, UTF16LE),
            Map.entry("utf-16le", UTF16LE), Map.entry("ucs2", UTF16LE), Map.entry("ucs-2", UTF16LE));
    private static final byte[] REPLACEMENT = {(byte) 0xEF, (byte) 0xBF, (byte) 0xBD};
    private static final int BYTE_MASK = 0xFF;
    private static final int ASCII_MASK = 0x7F;
    private static final int BITS_PER_BYTE = 8;
    private static final int BITS_PER_SEXTET = 6;
    private static final int SEXTET_COUNT = 64;
    private static final int HEX_RADIX = 16;
    private static final int ASCII_LIMIT = 128;
    private static final int NIBBLE_BITS = 4;
    private static final int UTF8_TWO_BYTES = 0x80;
    private static final int UTF8_THREE_BYTES = 0x800;
    private static final int SUPPLEMENTARY_UTF8_BYTES = 4;
    private static final int[] SEXTETS = sextets();

    private BufferEncodings() {
    }

    public static String canonical(String encoding) {
        return encoding == null ? null : ALIASES.get(encoding.toLowerCase(Locale.ROOT));
    }

    public static byte[] encode(String text, String encoding) {
        return switch (encoding) {
            case UTF8 -> utf8(text);
            case BASE64, BASE64URL -> fromBase64(text);
            case HEX -> fromHex(text);
            case UTF16LE -> utf16le(text);
            default -> latin1(text);
        };
    }

    public static String decode(byte[] bytes, int from, int to, String encoding) {
        final var length = Math.max(0, to - from);
        return switch (encoding) {
            case UTF8 -> new String(bytes, from, length, StandardCharsets.UTF_8);
            case BASE64 -> Base64.getEncoder().encodeToString(slice(bytes, from, length));
            case BASE64URL -> Base64.getUrlEncoder().withoutPadding().encodeToString(slice(bytes, from, length));
            case HEX -> HexFormat.of().formatHex(bytes, from, from + length);
            case UTF16LE -> utf16leText(bytes, from, length);
            case ASCII -> singleByteText(bytes, from, length, ASCII_MASK);
            default -> singleByteText(bytes, from, length, BYTE_MASK);
        };
    }

    public static int byteLength(String text, String encoding) {
        return encoding.equals(UTF8) ? utf8Length(text) : encode(text, encoding).length;
    }

    private static byte[] slice(byte[] bytes, int from, int length) {
        if (from == 0 && length == bytes.length) {
            return bytes;
        }
        final var slice = new byte[length];
        System.arraycopy(bytes, from, slice, 0, length);
        return slice;
    }

    private static byte[] utf8(String text) {
        final var out = new ByteArrayOutputStream(text.length());
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                out.writeBytes(Character.toString(Character.toCodePoint(c, text.charAt(i + 1)))
                        .getBytes(StandardCharsets.UTF_8));
                i++;
            } else if (Character.isSurrogate(c)) {
                out.writeBytes(REPLACEMENT);
            } else if (c < UTF8_TWO_BYTES) {
                out.write(c);
            } else {
                out.writeBytes(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
            }
        }
        return out.toByteArray();
    }

    private static int utf8Length(String text) {
        var length = 0;
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                length += SUPPLEMENTARY_UTF8_BYTES;
                i++;
            } else if (c < UTF8_TWO_BYTES) {
                length++;
            } else if (c < UTF8_THREE_BYTES) {
                length += 2;
            } else {
                length += REPLACEMENT.length;
            }
        }
        return length;
    }

    private static byte[] latin1(String text) {
        final var bytes = new byte[text.length()];
        for (var i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) text.charAt(i);
        }
        return bytes;
    }

    private static byte[] utf16le(String text) {
        final var bytes = new byte[text.length() * 2];
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            bytes[2 * i] = (byte) c;
            bytes[2 * i + 1] = (byte) (c >>> BITS_PER_BYTE);
        }
        return bytes;
    }

    private static String utf16leText(byte[] bytes, int from, int length) {
        final var text = new StringBuilder(length / 2);
        for (var i = 0; i + 1 < length; i += 2) {
            text.append((char) ((bytes[from + i] & BYTE_MASK) | (bytes[from + i + 1] & BYTE_MASK) << BITS_PER_BYTE));
        }
        return text.toString();
    }

    private static String singleByteText(byte[] bytes, int from, int length, int mask) {
        final var chars = new char[length];
        for (var i = 0; i < length; i++) {
            chars[i] = (char) (bytes[from + i] & mask);
        }
        return new String(chars);
    }

    private static int[] sextets() {
        final var table = new int[ASCII_LIMIT];
        java.util.Arrays.fill(table, -1);
        final var digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        for (var i = 0; i < digits.length(); i++) {
            table[digits.charAt(i)] = i;
        }
        table['+'] = SEXTET_COUNT - 2;
        table['-'] = SEXTET_COUNT - 2;
        table['/'] = SEXTET_COUNT - 1;
        table['_'] = SEXTET_COUNT - 1;
        return table;
    }

    private static byte[] fromBase64(String text) {
        final var out = new ByteArrayOutputStream(text.length() * 3 / 4);
        var buffer = 0;
        var bits = 0;
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (c == '=') {
                break;
            }
            final var value = c < SEXTETS.length ? SEXTETS[c] : -1;
            if (value < 0) {
                continue;
            }
            buffer = buffer << BITS_PER_SEXTET | value;
            bits += BITS_PER_SEXTET;
            if (bits >= BITS_PER_BYTE) {
                bits -= BITS_PER_BYTE;
                out.write(buffer >>> bits & BYTE_MASK);
            }
        }
        return out.toByteArray();
    }

    private static byte[] fromHex(String text) {
        final var out = new ByteArrayOutputStream(text.length() / 2);
        for (var i = 0; i + 1 < text.length(); i += 2) {
            final var high = hexValue(text.charAt(i));
            final var low = hexValue(text.charAt(i + 1));
            if (high < 0 || low < 0) {
                break;
            }
            out.write(high << NIBBLE_BITS | low);
        }
        return out.toByteArray();
    }

    private static int hexValue(char c) {
        return c < ASCII_LIMIT ? Character.digit(c, HEX_RADIX) : -1;
    }
}
