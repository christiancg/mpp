package org.ccg.mpp.simplejs.builtins.zlib;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.function.Function;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ZlibStreams {
    static final int CHUNK = 64 * 1024;
    static final int TICK_SHIFT = 10;
    static final int BYTE_MASK = 0xFF;
    private static final byte[] GZIP_HEADER = {0x1f, (byte) 0x8b, Deflater.DEFLATED, 0, 0, 0, 0, 0, 0, (byte) 0xff};

    private final InterpreterOps ops;
    private final Intrinsics intrinsics;

    private ZlibStreams(InterpreterOps ops, Intrinsics intrinsics) {
        this.ops = ops;
        this.intrinsics = intrinsics;
    }

    public static void install(JsObject natives, InterpreterOps ops, Intrinsics intrinsics) {
        final var streams = new ZlibStreams(ops, intrinsics);
        function(natives, "compressStart",
                args -> streams.handle(new Compressor(streams.format(args), ZlibArguments.level(arg(args, 1), ops))));
        function(natives, "compressPush", args -> streams.charged(streams.compressor(args).push(streams.input(args))));
        function(natives, "compressFinish", args -> streams.charged(streams.compressor(args).finish()));
        function(natives, "decompressStart", args -> streams.handle(new Decompressor(streams.format(args))));
        function(natives, "decompressPush", args -> streams.decompress(args, false));
        function(natives, "decompressFinish", args -> streams.decompress(args, true));
        function(natives, "decompressCheck", args -> {
            final var decompressor = (Decompressor) ((JsObject) arg(args, 0)).getInternalSlot();
            try {
                decompressor.check();
            } catch (Decompressor.InvalidData invalid) {
                decompressor.end();
                throw new JsThrowException(
                        intrinsics.makeError("TypeError", "DecompressionStream: " + invalid.getMessage()));
            }
            return JsUndefined.getInstance();
        });
        function(natives, "codecEnd", args -> {
            if (arg(args, 0) instanceof JsObject handle && handle.getInternalSlot() instanceof Codec codec) {
                codec.end();
            }
            return JsUndefined.getInstance();
        });
    }

    private static void function(JsObject target, String name, Function<List<JsValue>, JsValue> body) {
        target.defineValue(name, new JsNativeFunction(name, (_, args) -> body.apply(args)));
    }

    private ZlibFormat format(List<JsValue> args) {
        return switch (JsCoercion.toStr(arg(args, 0), ops)) {
            case "gzip" -> ZlibFormat.GZIP;
            case "deflate" -> ZlibFormat.ZLIB;
            default -> ZlibFormat.RAW;
        };
    }

    private JsObject handle(Codec codec) {
        final var handle = new JsObject();
        handle.setInternalSlot(codec);
        return handle;
    }

    private Compressor compressor(List<JsValue> args) {
        return (Compressor) ((JsObject) arg(args, 0)).getInternalSlot();
    }

    private byte[] input(List<JsValue> args) {
        final var bytes = ZlibArguments.bytes(arg(args, 1), ops);
        ops.tick(Math.max(1, bytes.length >> TICK_SHIFT));
        return bytes;
    }

    private JsValue charged(byte[] bytes) {
        ops.tick(Math.max(1, bytes.length >> TICK_SHIFT));
        return BufferBuiltins.wrap(bytes, ops, intrinsics);
    }

    private JsValue decompress(List<JsValue> args, boolean finish) {
        final var decompressor = (Decompressor) ((JsObject) arg(args, 0)).getInternalSlot();
        try {
            return BufferBuiltins.adopt(finish ? decompressor.finish() : decompressor.push(input(args), ops), ops,
                    intrinsics);
        } catch (Decompressor.InvalidData invalid) {
            decompressor.end();
            throw new JsThrowException(
                    intrinsics.makeError("TypeError", "DecompressionStream: " + invalid.getMessage()));
        }
    }

    interface Codec {
        void end();
    }

    static final class Compressor implements Codec {
        private final ZlibFormat format;
        private final Deflater deflater;
        private final CRC32 crc = new CRC32();
        private long size;
        private boolean headerWritten;

        Compressor(ZlibFormat format, int level) {
            this.format = format;
            this.deflater = new Deflater(level, format != ZlibFormat.ZLIB);
        }

        byte[] push(byte[] input) {
            final var out = new ByteArrayOutputStream();
            writeHeader(out);
            if (format == ZlibFormat.GZIP) {
                crc.update(input);
                size += input.length;
            }
            deflater.setInput(input);
            drain(out);
            return out.toByteArray();
        }

        byte[] finish() {
            final var out = new ByteArrayOutputStream();
            writeHeader(out);
            deflater.finish();
            final var chunk = new byte[CHUNK];
            while (!deflater.finished()) {
                out.write(chunk, 0, deflater.deflate(chunk));
            }
            if (format == ZlibFormat.GZIP) {
                writeIntLittleEndian(out, (int) crc.getValue());
                writeIntLittleEndian(out, (int) size);
            }
            end();
            return out.toByteArray();
        }

        private void writeHeader(ByteArrayOutputStream out) {
            if (format == ZlibFormat.GZIP && !headerWritten) {
                out.writeBytes(GZIP_HEADER);
                headerWritten = true;
            }
        }

        private void drain(ByteArrayOutputStream out) {
            final var chunk = new byte[CHUNK];
            var written = deflater.deflate(chunk);
            while (written > 0) {
                out.write(chunk, 0, written);
                written = deflater.deflate(chunk);
            }
        }

        @Override
        public void end() {
            deflater.end();
        }

        private static void writeIntLittleEndian(ByteArrayOutputStream out, int value) {
            for (var shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) {
                out.write((value >>> shift) & BYTE_MASK);
            }
        }
    }
}
