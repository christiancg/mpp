package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class TextCodecs {
    private static final char REPLACEMENT = '�';
    private static final char BOM = '﻿';

    private TextCodecs() {
    }

    static final class Encoder {
    }

    static final class Decoder {
        private final String encoding;
        private final boolean fatal;
        private final boolean ignoreBom;
        private byte[] pending = new byte[0];
        private boolean started;

        private Decoder(String encoding, boolean fatal, boolean ignoreBom) {
            this.encoding = encoding;
            this.fatal = fatal;
            this.ignoreBom = ignoreBom;
        }
    }

    static NativeClass<Encoder> encoderClass(WebApis web) {
        return new NativeClass<>("TextEncoder", 0, Encoder.class, web.getIntrinsics().proto(Proto.OBJECT), web.getOps(),
                _ -> new Encoder()).getter("encoding", _ -> new JsString("utf-8")).method("encode", 0, (_, _, args) -> {
                    final var input = arg(args, 0);
                    return web.uint8(utf8(input instanceof JsUndefined ? "" : JsCoercion.toStr(input, web.getOps())));
                }).method("encodeInto", 2, (_, _, args) -> encodeInto(web, args));
    }

    static NativeClass<Decoder> decoderClass(WebApis web) {
        return new NativeClass<>("TextDecoder", 0, Decoder.class, web.getIntrinsics().proto(Proto.OBJECT), web.getOps(),
                args -> newDecoder(web, args)).getter("encoding", decoder -> new JsString(decoder.encoding))
                .getter("fatal", decoder -> JsBoolean.of(decoder.fatal))
                .getter("ignoreBOM", decoder -> JsBoolean.of(decoder.ignoreBom))
                .method("decode", 0, (decoder, _, args) -> decode(web, decoder, args));
    }

    static byte[] utf8(String text) {
        final var out = new ByteArrayOutputStream(text.length() + 8);
        var index = 0;
        while (index < text.length()) {
            final var c = text.charAt(index);
            int codePoint = c;
            if (Character.isHighSurrogate(c) && index + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(index + 1))) {
                codePoint = Character.toCodePoint(c, text.charAt(++index));
            } else if (Character.isSurrogate(c)) {
                codePoint = REPLACEMENT;
            }
            writeUtf8(out, codePoint);
            index++;
        }
        return out.toByteArray();
    }

    private static void writeUtf8(ByteArrayOutputStream out, int codePoint) {
        if (codePoint < 0x80) {
            out.write(codePoint);
        } else if (codePoint < 0x800) {
            out.write(0xC0 | codePoint >> 6);
            out.write(0x80 | codePoint & 0x3F);
        } else if (codePoint < 0x10000) {
            out.write(0xE0 | codePoint >> 12);
            out.write(0x80 | codePoint >> 6 & 0x3F);
            out.write(0x80 | codePoint & 0x3F);
        } else {
            out.write(0xF0 | codePoint >> 18);
            out.write(0x80 | codePoint >> 12 & 0x3F);
            out.write(0x80 | codePoint >> 6 & 0x3F);
            out.write(0x80 | codePoint & 0x3F);
        }
    }

    private static JsValue encodeInto(WebApis web, List<JsValue> args) {
        final var source = JsCoercion.toStr(arg(args, 0), web.getOps());
        if (!(arg(args, 1) instanceof JsTypedArray target) || target.kind() != JsTypedArray.Kind.UINT8) {
            throw new TypeErrorException("TextEncoder.encodeInto expects a Uint8Array destination");
        }
        final var room = target.byteLength();
        final var bytes = target.getBuffer().getBytes();
        final var offset = target.byteOffset();
        var read = 0;
        var written = 0;
        while (read < source.length()) {
            final var c = source.charAt(read);
            final var pair = Character.isHighSurrogate(c) && read + 1 < source.length()
                    && Character.isLowSurrogate(source.charAt(read + 1));
            final var codePoint = pair
                    ? Character.toCodePoint(c, source.charAt(read + 1))
                    : Character.isSurrogate(c) ? REPLACEMENT : c;
            final var encoded = new ByteArrayOutputStream(4);
            writeUtf8(encoded, codePoint);
            if (written + encoded.size() > room) {
                break;
            }
            System.arraycopy(encoded.toByteArray(), 0, bytes, offset + written, encoded.size());
            written += encoded.size();
            read += pair ? 2 : 1;
        }
        final var result = new JsObject();
        result.setProto(web.getIntrinsics().proto(Proto.OBJECT));
        result.set("read", new JsNumber(read));
        result.set("written", new JsNumber(written));
        return result;
    }

    private static Decoder newDecoder(WebApis web, List<JsValue> args) {
        final var label = arg(args, 0);
        final var encoding = canonicalEncoding(
                label instanceof JsUndefined ? "utf-8" : JsCoercion.toStr(label, web.getOps()));
        final var options = arg(args, 1);
        return new Decoder(encoding, flag(web, options, "fatal"), flag(web, options, "ignoreBOM"));
    }

    private static boolean flag(WebApis web, JsValue options, String name) {
        return options instanceof JsObject object
                && JsCoercion.toBoolean(web.getOps().getMember(object, new JsString(name)));
    }

    static String canonicalEncoding(String label) {
        return switch (label.trim().toLowerCase(Locale.ROOT)) {
            case "unicode-1-1-utf-8", "unicode11utf8", "unicode20utf8", "utf-8", "utf8", "x-unicode20utf8" -> "utf-8";
            case "csunicode", "iso-10646-ucs-2", "ucs-2", "unicode", "unicodefeff", "utf-16", "utf-16le" -> "utf-16le";
            case "unicodefffe", "utf-16be" -> "utf-16be";
            case "ansi_x3.4-1968", "ascii", "cp1252", "cp819", "csisolatin1", "ibm819", "iso-8859-1", "iso-ir-100",
                    "iso8859-1", "iso88591", "iso_8859-1", "iso_8859-1:1987", "l1", "latin1", "us-ascii",
                    "windows-1252", "x-cp1252" ->
                "windows-1252";
            default -> throw new RangeErrorException("The encoding label provided ('" + label + "') is invalid.");
        };
    }

    private static JsValue decode(WebApis web, Decoder decoder, List<JsValue> args) {
        final var input = arg(args, 0);
        final var bytes = input instanceof JsUndefined ? new byte[0] : WebApis.bufferSource(input);
        if (bytes == null) {
            throw new TypeErrorException("TextDecoder.decode expects an ArrayBuffer, a TypedArray or a DataView");
        }
        final var stream = arg(args, 1) instanceof JsObject options
                && JsCoercion.toBoolean(web.getOps().getMember(options, new JsString("stream")));
        final var all = new byte[decoder.pending.length + bytes.length];
        System.arraycopy(decoder.pending, 0, all, 0, decoder.pending.length);
        System.arraycopy(bytes, 0, all, decoder.pending.length, bytes.length);
        final var text = "windows-1252".equals(decoder.encoding)
                ? windows1252(all, decoder)
                : decodeUnicode(all, decoder, stream);
        var result = text;
        if (!decoder.started && !decoder.ignoreBom && !result.isEmpty() && result.charAt(0) == BOM) {
            result = result.substring(1);
        }
        decoder.started = stream && (decoder.started || !text.isEmpty());
        if (!stream) {
            decoder.pending = new byte[0];
        }
        web.getOps().charge(result.length() * 2L);
        return new JsString(result);
    }

    private static String decodeUnicode(byte[] all, Decoder decoder, boolean stream) {
        final var charset = switch (decoder.encoding) {
            case "utf-16le" -> StandardCharsets.UTF_16LE;
            case "utf-16be" -> StandardCharsets.UTF_16BE;
            default -> StandardCharsets.UTF_8;
        };
        final CharsetDecoder coder = charset.newDecoder();
        final var action = decoder.fatal ? CodingErrorAction.REPORT : CodingErrorAction.REPLACE;
        coder.onMalformedInput(action).onUnmappableCharacter(action).replaceWith(String.valueOf(REPLACEMENT));
        final var in = ByteBuffer.wrap(all);
        final var out = CharBuffer.allocate(all.length * 2 + 2);
        final var result = coder.decode(in, out, !stream);
        if (result.isError()) {
            throw invalid(decoder);
        }
        if (!stream) {
            final var flushed = coder.flush(out);
            if (flushed.isError()) {
                throw invalid(decoder);
            }
        }
        decoder.pending = stream ? Arrays.copyOfRange(all, in.position(), all.length) : new byte[0];
        if (!stream && in.hasRemaining()) {
            if (decoder.fatal) {
                throw invalid(decoder);
            }
            out.put(REPLACEMENT);
        }
        out.flip();
        return out.toString();
    }

    private static TypeErrorException invalid(Decoder decoder) {
        return new TypeErrorException("The encoded data was not valid for encoding " + decoder.encoding);
    }

    private static final char[] WINDOWS_1252_HIGH = {'€', '\u0081', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹',
            'Œ', '\u008D', 'Ž', '\u008F', '\u0090', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ',
            '\u009D', 'ž', 'Ÿ'};

    private static String windows1252(byte[] all, Decoder decoder) {
        decoder.pending = new byte[0];
        final var out = new StringBuilder(all.length);
        for (final var b : all) {
            final var value = b & 0xFF;
            out.append(value >= 0x80 && value < 0xA0 ? WINDOWS_1252_HIGH[value - 0x80] : (char) value);
        }
        return out.toString();
    }
}
