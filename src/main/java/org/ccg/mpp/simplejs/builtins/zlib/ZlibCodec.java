package org.ccg.mpp.simplejs.builtins.zlib;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class ZlibCodec {
    private static final int CHUNK = 64 * 1024;
    private static final int GZIP_MAGIC_FIRST = 0x1f;
    private static final int GZIP_MAGIC_SECOND = 0x8b;
    private static final byte[] GZIP_HEADER = {GZIP_MAGIC_FIRST, (byte) GZIP_MAGIC_SECOND, Deflater.DEFLATED, 0, 0, 0,
            0, 0, 0, 3};
    private static final int BYTE_MASK = 0xFF;
    private static final int TICK_SHIFT = 10;

    private final InterpreterOps ops;
    private final Intrinsics intrinsics;

    ZlibCodec(InterpreterOps ops, Intrinsics intrinsics) {
        this.ops = ops;
        this.intrinsics = intrinsics;
    }

    JsValue compress(ZlibFormat format, List<JsValue> args) {
        final var input = ZlibArguments.bytes(arg(args, 0), ops);
        final var level = ZlibArguments.level(arg(args, 1), ops);
        try (var deflater = new Deflater(level, format != ZlibFormat.ZLIB)) {
            deflater.setInput(input);
            deflater.finish();
            final var out = new ByteArrayOutputStream(Math.max(64, input.length / 2));
            if (format == ZlibFormat.GZIP) {
                out.writeBytes(GZIP_HEADER);
            }
            final var chunk = new byte[CHUNK];
            while (!deflater.finished()) {
                out.write(chunk, 0, deflater.deflate(chunk));
                pace(CHUNK);
            }
            if (format == ZlibFormat.GZIP) {
                final var crc = new CRC32();
                crc.update(input);
                writeIntLittleEndian(out, (int) crc.getValue());
                writeIntLittleEndian(out, input.length);
            }
            return BufferBuiltins.wrap(out.toByteArray(), ops, intrinsics);
        }
    }

    JsValue decompress(ZlibFormat format, List<JsValue> args) {
        final var input = ZlibArguments.bytes(arg(args, 0), ops);
        final var limit = ZlibArguments.maxOutputLength(arg(args, 1), ops);
        final var inflater = format == ZlibFormat.GZIP ? null : new Inflater(format == ZlibFormat.RAW);
        try (InputStream stream = open(format, input, inflater)) {
            final var out = new ByteArrayOutputStream(Math.max(64, input.length * 2));
            final var chunk = new byte[CHUNK];
            var read = stream.read(chunk);
            while (read != -1) {
                if (out.size() + (long) read > limit) {
                    throw new JsThrowException(intrinsics.makeError("RangeError",
                            "zlib: the output is larger than maxOutputLength (" + limit + " bytes)"));
                }
                ops.charge(read);
                pace(read);
                out.write(chunk, 0, read);
                read = stream.read(chunk);
            }
            return BufferBuiltins.adopt(out.toByteArray(), ops, intrinsics);
        } catch (EOFException truncated) {
            throw failure("unexpected end of file", "Z_BUF_ERROR");
        } catch (IOException invalid) {
            throw failure(invalid.getMessage() == null ? "invalid data" : invalid.getMessage(), "Z_DATA_ERROR");
        } finally {
            if (inflater != null) {
                inflater.end();
            }
        }
    }

    JsValue unzip(List<JsValue> args) {
        final var input = ZlibArguments.bytes(arg(args, 0), ops);
        final var gzip = input.length >= 2 && (input[0] & BYTE_MASK) == GZIP_MAGIC_FIRST
                && (input[1] & BYTE_MASK) == GZIP_MAGIC_SECOND;
        return decompress(gzip ? ZlibFormat.GZIP : ZlibFormat.ZLIB, args);
    }

    JsValue crc32(List<JsValue> args) {
        final var input = ZlibArguments.bytes(arg(args, 0), ops);
        final var seed = arg(args, 1);
        pace(input.length);
        final var start = seed instanceof JsUndefined ? 0L : ZlibArguments.unsigned32(seed);
        return new JsNumber(Crc32.update(start, input));
    }

    private static InputStream open(ZlibFormat format, byte[] input, Inflater inflater) throws IOException {
        final var source = new ByteArrayInputStream(input);
        return format == ZlibFormat.GZIP
                ? new GZIPInputStream(source, CHUNK)
                : new InflaterInputStream(source, inflater, CHUNK);
    }

    private JsThrowException failure(String message, String code) {
        final var error = intrinsics.makeError("Error", "zlib: " + message);
        error.set("code", new JsString(code));
        return new JsThrowException(error);
    }

    private void pace(long bytes) {
        ops.tick(Math.max(1, bytes >> TICK_SHIFT));
    }

    private static void writeIntLittleEndian(ByteArrayOutputStream out, int value) {
        for (var shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) {
            out.write((value >>> shift) & BYTE_MASK);
        }
    }
}
