package org.ccg.mpp.simplejs.builtins.zlib;

final class Crc32 {
    private static final long POLYNOMIAL = 0xEDB8_8320L;
    private static final long MASK = 0xFFFF_FFFFL;
    private static final int BYTE_MASK = 0xFF;
    private static final long[] TABLE = table();

    private Crc32() {
    }

    static long update(long crc, byte[] bytes) {
        var value = crc ^ MASK;
        for (final var b : bytes) {
            value = TABLE[(int) ((value ^ b) & BYTE_MASK)] ^ (value >>> Byte.SIZE);
        }
        return value ^ MASK;
    }

    private static long[] table() {
        final var table = new long[BYTE_MASK + 1];
        for (var n = 0; n < table.length; n++) {
            var c = (long) n;
            for (var bit = 0; bit < Byte.SIZE; bit++) {
                c = (c & 1) != 0 ? POLYNOMIAL ^ (c >>> 1) : c >>> 1;
            }
            table[n] = c;
        }
        return table;
    }
}
