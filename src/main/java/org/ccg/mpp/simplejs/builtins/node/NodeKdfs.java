package org.ccg.mpp.simplejs.builtins.node;

import java.io.ByteArrayOutputStream;
import org.ccg.mpp.simplejs.builtins.CryptoMacs;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;

final class NodeKdfs {
    static final long MAX_ITERATIONS = 10_000_000L;
    static final long MAX_KEY_LENGTH = 1L << 20;
    private static final int SCRYPT_BLOCK = 128;
    private static final int WORDS_PER_BLOCK = 32;
    private static final int SALSA_ROUNDS = 8;
    private static final int SALSA_WORDS = 16;
    private static final long MAX_HKDF_BLOCKS = 255;

    private NodeKdfs() {
    }

    static byte[] pbkdf2(String digest, byte[] password, byte[] salt, double iterations, double length,
            InterpreterOps ops, Intrinsics intrinsics) {
        final var macName = NodeDigests.macName(digest, intrinsics);
        return CryptoMacs.pbkdf2Bytes(macName, password, salt,
                bounded("iterations", iterations, 1, MAX_ITERATIONS, intrinsics),
                bounded("keylen", length, 0, MAX_KEY_LENGTH, intrinsics), ops);
    }

    static byte[] hkdf(String digest, byte[] key, byte[] salt, byte[] info, double length, InterpreterOps ops,
            Intrinsics intrinsics) {
        final var extract = NodeDigests.mac(digest, salt, intrinsics);
        final var pseudoRandom = extract.doFinal(key);
        final var hashLength = pseudoRandom.length;
        final var size = bounded("keylen", length, 0, MAX_HKDF_BLOCKS * hashLength, intrinsics);
        final var expand = NodeDigests.mac(digest, pseudoRandom, intrinsics);
        final var out = new ByteArrayOutputStream(size);
        var previous = new byte[0];
        for (var counter = 1; out.size() < size; counter++) {
            InterpreterOps.paceWork(ops, info.length);
            expand.update(previous);
            expand.update(info);
            expand.update((byte) counter);
            previous = expand.doFinal();
            out.write(previous, 0, Math.min(previous.length, size - out.size()));
        }
        return out.toByteArray();
    }

    static byte[] scrypt(byte[] password, byte[] salt, double length, double cost, double blockSize,
            double parallelization, double maxmem, InterpreterOps ops, Intrinsics intrinsics) {
        final var keyLength = bounded("keylen", length, 0, MAX_KEY_LENGTH, intrinsics);
        final var n = (long) cost;
        final var r = (long) blockSize;
        final var p = (long) parallelization;
        final var memory = SCRYPT_BLOCK * n * r;
        if (cost != n || n < 2 || (n & (n - 1)) != 0 || blockSize != r || r < 1 || parallelization != p || p < 1
                || r * p >= 1L << 30 || memory > maxmem || memory > Integer.MAX_VALUE
                || SCRYPT_BLOCK * r * p > Integer.MAX_VALUE) {
            throw NodeErrors.withCode(intrinsics, "RangeError", "ERR_CRYPTO_INVALID_SCRYPT_PARAMS",
                    "Invalid scrypt params: N must be a power of two above 1, r and p positive and 128 * N * r at"
                            + " most maxmem (" + (long) maxmem + " bytes)");
        }
        InterpreterOps.charge(ops, memory);
        try {
            final var blockBytes = (int) (SCRYPT_BLOCK * r);
            final var blocks = CryptoMacs.pbkdf2Bytes("HmacSHA256", password, salt, 1, (int) (blockBytes * p), ops);
            for (var index = 0; index < p; index++) {
                roMix(blocks, index * blockBytes, (int) r, (int) n, ops);
            }
            return CryptoMacs.pbkdf2Bytes("HmacSHA256", password, blocks, 1, keyLength, ops);
        } finally {
            InterpreterOps.release(ops, memory);
        }
    }

    private static void roMix(byte[] bytes, int offset, int r, int n, InterpreterOps ops) {
        final var words = WORDS_PER_BLOCK * r;
        final var x = new int[words];
        for (var index = 0; index < words; index++) {
            x[index] = littleEndian(bytes, offset + index * 4);
        }
        final var v = new int[words * n];
        final var scratch = new int[words];
        for (var index = 0; index < n; index++) {
            InterpreterOps.pace(ops, index);
            System.arraycopy(x, 0, v, index * words, words);
            blockMix(x, scratch, r);
        }
        for (var index = 0; index < n; index++) {
            InterpreterOps.pace(ops, index);
            final var j = x[(2 * r - 1) * SALSA_WORDS] & (n - 1);
            for (var k = 0; k < words; k++) {
                x[k] ^= v[j * words + k];
            }
            blockMix(x, scratch, r);
        }
        for (var index = 0; index < words; index++) {
            final var word = x[index];
            final var at = offset + index * 4;
            bytes[at] = (byte) word;
            bytes[at + 1] = (byte) (word >>> 8);
            bytes[at + 2] = (byte) (word >>> 16);
            bytes[at + 3] = (byte) (word >>> 24);
        }
    }

    private static void blockMix(int[] block, int[] scratch, int r) {
        final var x = new int[SALSA_WORDS];
        System.arraycopy(block, (2 * r - 1) * SALSA_WORDS, x, 0, SALSA_WORDS);
        for (var index = 0; index < 2 * r; index++) {
            for (var k = 0; k < SALSA_WORDS; k++) {
                x[k] ^= block[index * SALSA_WORDS + k];
            }
            salsa(x);
            final var target = (index % 2 == 0 ? index / 2 : r + index / 2) * SALSA_WORDS;
            System.arraycopy(x, 0, scratch, target, SALSA_WORDS);
        }
        System.arraycopy(scratch, 0, block, 0, scratch.length);
    }

    private static void salsa(int[] b) {
        final var x = b.clone();
        for (var round = 0; round < SALSA_ROUNDS; round += 2) {
            quarter(x, 4, 0, 12, 7);
            quarter(x, 8, 4, 0, 9);
            quarter(x, 12, 8, 4, 13);
            quarter(x, 0, 12, 8, 18);
            quarter(x, 9, 5, 1, 7);
            quarter(x, 13, 9, 5, 9);
            quarter(x, 1, 13, 9, 13);
            quarter(x, 5, 1, 13, 18);
            quarter(x, 14, 10, 6, 7);
            quarter(x, 2, 14, 10, 9);
            quarter(x, 6, 2, 14, 13);
            quarter(x, 10, 6, 2, 18);
            quarter(x, 3, 15, 11, 7);
            quarter(x, 7, 3, 15, 9);
            quarter(x, 11, 7, 3, 13);
            quarter(x, 15, 11, 7, 18);
            quarter(x, 1, 0, 3, 7);
            quarter(x, 2, 1, 0, 9);
            quarter(x, 3, 2, 1, 13);
            quarter(x, 0, 3, 2, 18);
            quarter(x, 6, 5, 4, 7);
            quarter(x, 7, 6, 5, 9);
            quarter(x, 4, 7, 6, 13);
            quarter(x, 5, 4, 7, 18);
            quarter(x, 11, 10, 9, 7);
            quarter(x, 8, 11, 10, 9);
            quarter(x, 9, 8, 11, 13);
            quarter(x, 10, 9, 8, 18);
            quarter(x, 12, 15, 14, 7);
            quarter(x, 13, 12, 15, 9);
            quarter(x, 14, 13, 12, 13);
            quarter(x, 15, 14, 13, 18);
        }
        for (var index = 0; index < SALSA_WORDS; index++) {
            b[index] += x[index];
        }
    }

    private static void quarter(int[] x, int target, int a, int b, int shift) {
        x[target] ^= Integer.rotateLeft(x[a] + x[b], shift);
    }

    private static int littleEndian(byte[] bytes, int at) {
        return (bytes[at] & 0xFF) | (bytes[at + 1] & 0xFF) << 8 | (bytes[at + 2] & 0xFF) << 16
                | (bytes[at + 3] & 0xFF) << 24;
    }

    static int bounded(String name, double value, long min, long max, Intrinsics intrinsics) {
        if (!(value >= min && value <= max && value == Math.rint(value))) {
            throw NodeErrors.outOfRange(intrinsics, name, ">= " + min + " && <= " + max, Double.toString(value));
        }
        return (int) value;
    }
}
