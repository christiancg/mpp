package org.ccg.mpp.simplejs.builtins.zlib;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;

final class Decompressor implements ZlibStreams.Codec {
    private static final int GZIP_FIXED_HEADER = 10;
    private static final int GZIP_TRAILER = 8;
    private static final int FLAG_HEADER_CRC = 2;
    private static final int FLAG_EXTRA = 4;
    private static final int FLAG_NAME = 8;
    private static final int FLAG_COMMENT = 16;
    private static final int GZIP_ID1 = 0x1f;
    private static final int GZIP_ID2 = 0x8b;
    private static final int DEFLATE_METHOD = 8;
    private static final long UINT_MASK = 0xFFFF_FFFFL;

    static final class InvalidData extends Exception {
        InvalidData(String message) {
            super(message);
        }
    }

    private enum Phase {
        HEADER, BODY, TRAILER, DONE
    }

    private final ZlibFormat format;
    private final Inflater inflater;
    private final CRC32 crc = new CRC32();
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private Phase phase;
    private long size;
    private String junk;

    Decompressor(ZlibFormat format) {
        this.format = format;
        this.inflater = new Inflater(format != ZlibFormat.ZLIB);
        this.phase = format == ZlibFormat.GZIP ? Phase.HEADER : Phase.BODY;
    }

    byte[] push(byte[] input, InterpreterOps ops) throws InvalidData {
        check();
        final var out = new ByteArrayOutputStream();
        var data = input;
        if (phase == Phase.HEADER) {
            pending.writeBytes(data);
            final var buffered = pending.toByteArray();
            final var headerLength = gzipHeaderLength(buffered);
            if (headerLength < 0) {
                return new byte[0];
            }
            pending.reset();
            phase = Phase.BODY;
            data = Arrays.copyOfRange(buffered, headerLength, buffered.length);
        }
        if (phase == Phase.BODY) {
            data = inflate(data, out, ops);
        }
        if (phase == Phase.TRAILER) {
            pending.writeBytes(data);
            checkTrailer();
        } else if (phase == Phase.DONE && data.length > 0) {
            junk = "Junk found after end of compressed data.";
        }
        return out.toByteArray();
    }

    void check() throws InvalidData {
        if (junk != null) {
            throw new InvalidData(junk);
        }
    }

    byte[] finish() throws InvalidData {
        check();
        if (phase != Phase.DONE) {
            throw new InvalidData("The compressed data ended before the end of the stream.");
        }
        end();
        return new byte[0];
    }

    private byte[] inflate(byte[] data, ByteArrayOutputStream out, InterpreterOps ops) throws InvalidData {
        inflater.setInput(data);
        final var chunk = new byte[ZlibStreams.CHUNK];
        try {
            while (!inflater.finished()) {
                final var read = inflater.inflate(chunk);
                if (read > 0) {
                    ops.charge(read);
                    ops.tick(Math.max(1, read >> ZlibStreams.TICK_SHIFT));
                    out.write(chunk, 0, read);
                    crc.update(chunk, 0, read);
                    size += read;
                } else {
                    break;
                }
            }
        } catch (DataFormatException invalid) {
            throw new InvalidData(invalid.getMessage() == null ? "invalid compressed data" : invalid.getMessage());
        }
        if (inflater.needsDictionary()) {
            throw new InvalidData("A preset dictionary is not supported.");
        }
        if (!inflater.finished()) {
            return new byte[0];
        }
        final var remaining = inflater.getRemaining();
        phase = format == ZlibFormat.GZIP ? Phase.TRAILER : Phase.DONE;
        return Arrays.copyOfRange(data, data.length - remaining, data.length);
    }

    private void checkTrailer() throws InvalidData {
        final var buffered = pending.toByteArray();
        if (buffered.length < GZIP_TRAILER) {
            return;
        }
        final var expectedCrc = littleEndian(buffered, 0);
        final var expectedSize = littleEndian(buffered, 4);
        if (expectedCrc != crc.getValue()) {
            throw new InvalidData("The gzip data failed its CRC check.");
        }
        if (expectedSize != (size & UINT_MASK)) {
            throw new InvalidData("The gzip data length does not match its trailer.");
        }
        pending.reset();
        phase = Phase.DONE;
        if (buffered.length > GZIP_TRAILER) {
            junk = "Junk found after end of compressed data.";
        }
    }

    private static int gzipHeaderLength(byte[] buffer) throws InvalidData {
        if (buffer.length >= 1 && (buffer[0] & ZlibStreams.BYTE_MASK) != GZIP_ID1
                || buffer.length >= 2 && (buffer[1] & ZlibStreams.BYTE_MASK) != GZIP_ID2) {
            throw new InvalidData("Incorrect gzip header.");
        }
        if (buffer.length >= 3 && buffer[2] != DEFLATE_METHOD) {
            throw new InvalidData("Unknown gzip compression method.");
        }
        if (buffer.length < GZIP_FIXED_HEADER) {
            return -1;
        }
        final var flags = buffer[3] & ZlibStreams.BYTE_MASK;
        var at = GZIP_FIXED_HEADER;
        if ((flags & FLAG_EXTRA) != 0) {
            if (buffer.length < at + 2) {
                return -1;
            }
            at += 2 + ((buffer[at] & ZlibStreams.BYTE_MASK) | (buffer[at + 1] & ZlibStreams.BYTE_MASK) << 8);
        }
        for (final var flag : new int[]{FLAG_NAME, FLAG_COMMENT}) {
            if ((flags & flag) != 0) {
                while (at < buffer.length && buffer[at] != 0) {
                    at++;
                }
                at++;
            }
        }
        if ((flags & FLAG_HEADER_CRC) != 0) {
            at += 2;
        }
        return at <= buffer.length ? at : -1;
    }

    private static long littleEndian(byte[] bytes, int at) {
        return (bytes[at] & ZlibStreams.BYTE_MASK | (bytes[at + 1] & ZlibStreams.BYTE_MASK) << 8
                | (bytes[at + 2] & ZlibStreams.BYTE_MASK) << 16 | (long) (bytes[at + 3] & ZlibStreams.BYTE_MASK) << 24)
                & UINT_MASK;
    }

    @Override
    public void end() {
        inflater.end();
    }
}
