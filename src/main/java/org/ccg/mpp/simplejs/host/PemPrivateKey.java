package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

public final class PemPrivateKey {
    private static final String BEGIN = "-----BEGIN ";
    private static final String DASHES = "-----";
    private static final String PKCS8 = "PRIVATE KEY";
    private static final String PKCS1_RSA = "RSA PRIVATE KEY";
    private static final String SEC1_EC = "EC PRIVATE KEY";
    private static final List<String> ALGORITHMS = List.of("RSA", "EC", "EdDSA", "RSASSA-PSS");
    private static final byte[] RSA_ALGORITHM = {0x30, 0x0D, 0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86,
            (byte) 0xF7, 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00};
    private static final byte[] EC_PUBLIC_KEY_OID = {0x06, 0x07, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02,
            0x01};
    private static final byte[] VERSION_ZERO = {0x02, 0x01, 0x00};
    private static final int TAG_SEQUENCE = 0x30;
    private static final int TAG_OCTET_STRING = 0x04;
    private static final int TAG_EC_PARAMETERS = 0xA0;
    private static final int LONG_LENGTH = 0x80;
    private static final int BYTE_MASK = 0xFF;

    private PemPrivateKey() {
    }

    public static PrivateKey parse(String pem) throws GeneralSecurityException {
        var from = pem.indexOf(BEGIN);
        while (from >= 0) {
            final var labelEnd = pem.indexOf(DASHES, from + BEGIN.length());
            if (labelEnd < 0) {
                break;
            }
            final var label = pem.substring(from + BEGIN.length(), labelEnd);
            final var footer = "-----END " + label + DASHES;
            final var end = pem.indexOf(footer, labelEnd);
            if (end < 0) {
                break;
            }
            final var body = pem.substring(labelEnd + DASHES.length(), end);
            switch (label) {
                case PKCS8 -> {
                    return keyOf(decode(body));
                }
                case PKCS1_RSA -> {
                    return keyOf(pkcs8(RSA_ALGORITHM, decode(body)));
                }
                case SEC1_EC -> {
                    final var sec1 = decode(body);
                    return keyOf(pkcs8(sequence(EC_PUBLIC_KEY_OID, curveOf(sec1)), sec1));
                }
                default -> from = pem.indexOf(BEGIN, end + footer.length());
            }
        }
        throw new GeneralSecurityException("no unencrypted PKCS#8, RSA or EC private key in the key option");
    }

    private static byte[] decode(String body) throws GeneralSecurityException {
        if (body.contains("ENCRYPTED")) {
            throw new GeneralSecurityException("an encrypted private key is not supported");
        }
        try {
            return Base64.getMimeDecoder().decode(body.trim());
        } catch (IllegalArgumentException invalid) {
            throw new GeneralSecurityException("the private key is not valid base64", invalid);
        }
    }

    private static PrivateKey keyOf(byte[] pkcs8) throws GeneralSecurityException {
        GeneralSecurityException last = null;
        for (final var algorithm : ALGORITHMS) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            } catch (GeneralSecurityException refused) {
                last = refused;
            }
        }
        throw new GeneralSecurityException("the private key could not be read", last);
    }

    private static byte[] pkcs8(byte[] algorithm, byte[] key) {
        return sequence(VERSION_ZERO, algorithm, tlv(TAG_OCTET_STRING, key));
    }

    private static byte[] curveOf(byte[] sec1) throws GeneralSecurityException {
        final var reader = new Reader(sec1);
        final var outer = reader.next();
        if (outer.tag() != TAG_SEQUENCE) {
            throw new GeneralSecurityException("the EC private key is not a DER sequence");
        }
        final var fields = new Reader(Arrays.copyOfRange(sec1, outer.start(), outer.end()));
        while (fields.hasNext()) {
            final var field = fields.next();
            if (field.tag() == TAG_EC_PARAMETERS) {
                return Arrays.copyOfRange(fields.bytes, field.start(), field.end());
            }
        }
        throw new GeneralSecurityException("the EC private key does not name its curve");
    }

    private static byte[] sequence(byte[]... parts) {
        final var content = new ByteArrayOutputStream();
        for (final var part : parts) {
            content.writeBytes(part);
        }
        return tlv(TAG_SEQUENCE, content.toByteArray());
    }

    private static byte[] tlv(int tag, byte[] value) {
        final var out = new ByteArrayOutputStream();
        out.write(tag);
        final var length = value.length;
        if (length < LONG_LENGTH) {
            out.write(length);
        } else {
            final var octets = (Integer.SIZE - Integer.numberOfLeadingZeros(length) + Byte.SIZE - 1) / Byte.SIZE;
            out.write(LONG_LENGTH | octets);
            for (var shift = (octets - 1) * Byte.SIZE; shift >= 0; shift -= Byte.SIZE) {
                out.write((length >>> shift) & BYTE_MASK);
            }
        }
        out.writeBytes(value);
        return out.toByteArray();
    }

    private record Element(int tag, int start, int end) {
    }

    private static final class Reader {
        private final byte[] bytes;
        private int position;

        private Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        private boolean hasNext() {
            return position < bytes.length;
        }

        private Element next() throws GeneralSecurityException {
            if (position + 2 > bytes.length) {
                throw new GeneralSecurityException("truncated DER in the private key");
            }
            final var tag = bytes[position++] & BYTE_MASK;
            var length = bytes[position++] & BYTE_MASK;
            if (length >= LONG_LENGTH) {
                final var octets = length & ~LONG_LENGTH;
                if (octets == 0 || octets > Integer.BYTES || position + octets > bytes.length) {
                    throw new GeneralSecurityException("invalid DER length in the private key");
                }
                length = 0;
                for (var i = 0; i < octets; i++) {
                    length = (length << Byte.SIZE) | (bytes[position++] & BYTE_MASK);
                }
            }
            if (length < 0 || position + length > bytes.length) {
                throw new GeneralSecurityException("truncated DER in the private key");
            }
            final var element = new Element(tag, position, position + length);
            position += length;
            return element;
        }
    }
}
