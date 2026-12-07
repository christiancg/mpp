package org.ccg.mpp.simplejs.builtins.node;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;

final class NodeCiphers {
    static final List<String> NAMES = List.of("aes-128-cbc", "aes-192-cbc", "aes-256-cbc", "aes-128-ctr", "aes-192-ctr",
            "aes-256-ctr", "aes-128-ecb", "aes-192-ecb", "aes-256-ecb", "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
            "chacha20-poly1305");
    private static final String CHACHA = "chacha20-poly1305";
    private static final int CHACHA_KEY_BYTES = 32;
    private static final int CHACHA_NONCE_BYTES = 12;
    private static final int AES_BLOCK = 16;
    private static final int DEFAULT_TAG_BYTES = 16;
    private static final int MIN_GCM_TAG_BYTES = 4;
    private static final int BITS_PER_BYTE = 8;

    private NodeCiphers() {
    }

    static final class Handle {
        private final String mode;
        private final boolean decrypt;
        private final SecretKeySpec key;
        private final byte[] iv;
        private Cipher cipher;
        private boolean padding = true;
        private int tagBytes;
        private byte[] tag;
        private long fed;
        private final ByteArrayOutputStream pendingAad = new ByteArrayOutputStream();
        private final ByteArrayOutputStream pendingData = new ByteArrayOutputStream();

        private Handle(String mode, boolean decrypt, SecretKeySpec key, byte[] iv, int tagBytes) {
            this.mode = mode;
            this.decrypt = decrypt;
            this.key = key;
            this.iv = iv;
            this.tagBytes = tagBytes;
        }

        private boolean isAead() {
            return "gcm".equals(mode) || CHACHA.equals(mode);
        }

        private boolean buffers() {
            return decrypt && isAead();
        }
    }

    static Handle create(String algorithm, byte[] key, byte[] iv, boolean decrypt, double tagLength,
            Intrinsics intrinsics) {
        final var name = algorithm.toLowerCase(Locale.ROOT);
        if (!NAMES.contains(name)) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_UNKNOWN_CIPHER", "Unknown cipher");
        }
        final var mode = CHACHA.equals(name) ? CHACHA : name.substring(name.lastIndexOf('-') + 1);
        final var keyBytes = CHACHA.equals(name)
                ? CHACHA_KEY_BYTES
                : Integer.parseInt(name.substring(4, 7)) / BITS_PER_BYTE;
        if (key.length != keyBytes) {
            throw NodeErrors.withCode(intrinsics, "RangeError", "ERR_CRYPTO_INVALID_KEYLEN", "Invalid key length");
        }
        final var ivBytes = switch (mode) {
            case "ecb" -> 0;
            case CHACHA -> CHACHA_NONCE_BYTES;
            case "gcm" -> iv == null || iv.length == 0 ? -1 : iv.length;
            default -> AES_BLOCK;
        };
        if (iv == null ? ivBytes > 0 : iv.length != ivBytes) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_IV",
                    "Invalid initialization vector");
        }
        final var tagBytes = Double.isNaN(tagLength) ? DEFAULT_TAG_BYTES : (int) tagLength;
        if ("gcm".equals(mode) && !Double.isNaN(tagLength)
                && (tagBytes < MIN_GCM_TAG_BYTES || tagBytes > AES_BLOCK || tagBytes != tagLength)) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_AUTH_TAG",
                    "Invalid authentication tag length: " + (long) tagLength);
        }
        return new Handle(mode, decrypt, new SecretKeySpec(key, CHACHA.equals(mode) ? "ChaCha20" : "AES"), iv,
                tagBytes);
    }

    static void setPadding(Handle handle, boolean padding) {
        handle.padding = padding;
    }

    static void setAad(Handle handle, byte[] aad, Intrinsics intrinsics) {
        if (!handle.isAead()) {
            throw invalidState(intrinsics, "setAAD is only available on an authenticated cipher");
        }
        if (handle.buffers()) {
            handle.pendingAad.writeBytes(aad);
        } else {
            cipher(handle, intrinsics).updateAAD(aad);
        }
    }

    static void setAuthTag(Handle handle, byte[] tag, Intrinsics intrinsics) {
        if (!handle.isAead() || !handle.decrypt) {
            throw invalidState(intrinsics, "setAuthTag is only available on an authenticated decipher");
        }
        if (tag.length < MIN_GCM_TAG_BYTES || tag.length > AES_BLOCK
                || CHACHA.equals(handle.mode) && tag.length != DEFAULT_TAG_BYTES) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_AUTH_TAG",
                    "Invalid authentication tag length: " + tag.length);
        }
        handle.tagBytes = tag.length;
        handle.tag = tag.clone();
    }

    static byte[] authTag(Handle handle, Intrinsics intrinsics) {
        if (handle.decrypt || handle.tag == null) {
            throw invalidState(intrinsics, "getAuthTag is only available after final() on an authenticated cipher");
        }
        return handle.tag.clone();
    }

    static byte[] update(Handle handle, byte[] data, InterpreterOps ops, Intrinsics intrinsics) {
        InterpreterOps.paceWork(ops, data.length);
        if (handle.buffers()) {
            InterpreterOps.charge(ops, data.length);
            handle.pendingData.writeBytes(data);
            return new byte[0];
        }
        handle.fed += data.length;
        final var out = cipher(handle, intrinsics).update(data);
        return out == null ? new byte[0] : out;
    }

    static byte[] doFinal(Handle handle, Intrinsics intrinsics) {
        if (handle.buffers() && handle.tag == null) {
            throw NodeErrors.withCode(intrinsics, "Error", "ERR_OSSL_TAG_NOT_SET",
                    "error:1C800077:Provider routines::tag not set");
        }
        final var cipher = cipher(handle, intrinsics);
        if (handle.decrypt && handle.padding && handle.fed == 0 && !handle.isAead() && !"ctr".equals(handle.mode)) {
            throw wrongFinalBlockLength(intrinsics);
        }
        try {
            if (handle.buffers()) {
                cipher.updateAAD(handle.pendingAad.toByteArray());
                handle.pendingData.writeBytes(handle.tag);
                return cipher.doFinal(handle.pendingData.toByteArray());
            }
            final var out = cipher.doFinal();
            if (handle.isAead()) {
                handle.tag = Arrays.copyOfRange(out, out.length - handle.tagBytes, out.length);
                return Arrays.copyOf(out, out.length - handle.tagBytes);
            }
            return out;
        } catch (IllegalBlockSizeException rejected) {
            throw wrongFinalBlockLength(intrinsics);
        } catch (GeneralSecurityException rejected) {
            throw handle.decrypt
                    ? NodeErrors.withCode(intrinsics, "Error", "ERR_OSSL_BAD_DECRYPT",
                            "error:1C800064:Provider routines::bad decrypt")
                    : wrongFinalBlockLength(intrinsics);
        }
    }

    private static JsThrowException wrongFinalBlockLength(Intrinsics intrinsics) {
        return NodeErrors.withCode(intrinsics, "Error", "ERR_OSSL_WRONG_FINAL_BLOCK_LENGTH",
                "error:1C80006B:Provider routines::wrong final block length");
    }

    private static Cipher cipher(Handle handle, Intrinsics intrinsics) {
        if (handle.cipher != null) {
            return handle.cipher;
        }
        try {
            final var opmode = handle.decrypt ? Cipher.DECRYPT_MODE : Cipher.ENCRYPT_MODE;
            final var cipher = switch (handle.mode) {
                case CHACHA -> Cipher.getInstance("ChaCha20-Poly1305");
                case "gcm" -> Cipher.getInstance("AES/GCM/NoPadding");
                case "ctr" -> Cipher.getInstance("AES/CTR/NoPadding");
                default -> Cipher.getInstance("AES/" + handle.mode.toUpperCase(Locale.ROOT) + "/"
                        + (handle.padding ? "PKCS5Padding" : "NoPadding"));
            };
            switch (handle.mode) {
                case "ecb" -> cipher.init(opmode, handle.key);
                case "gcm" ->
                    cipher.init(opmode, handle.key, new GCMParameterSpec(handle.tagBytes * BITS_PER_BYTE, handle.iv));
                default -> cipher.init(opmode, handle.key, new IvParameterSpec(handle.iv));
            }
            handle.cipher = cipher;
            return cipher;
        } catch (GeneralSecurityException refused) {
            throw NodeErrors.withCode(intrinsics, "Error", "ERR_CRYPTO_INVALID_STATE",
                    "The cipher could not start: " + refused.getMessage());
        }
    }

    private static RuntimeException invalidState(Intrinsics intrinsics, String message) {
        return NodeErrors.withCode(intrinsics, "Error", "ERR_CRYPTO_INVALID_STATE", message);
    }
}
