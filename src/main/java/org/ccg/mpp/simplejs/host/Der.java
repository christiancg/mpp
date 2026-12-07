package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;

final class Der {
    static final int TAG_BIT_STRING = 0x03;
    static final int TAG_OCTET_STRING = 0x04;
    static final int TAG_SEQUENCE = 0x30;
    private static final int LONG_LENGTH = 0x80;
    private static final int BYTE_MASK = 0xFF;

    private Der() {
    }

    static byte[] sequence(byte[]... parts) {
        final var content = new ByteArrayOutputStream();
        for (final var part : parts) {
            content.writeBytes(part);
        }
        return tlv(TAG_SEQUENCE, content.toByteArray());
    }

    static byte[] tlv(int tag, byte[] value) {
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

    record Element(int tag, int start, int end) {
    }

    static final class Reader {
        private final byte[] bytes;
        private int position;

        Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        byte[] bytes() {
            return bytes;
        }

        boolean hasNext() {
            return position < bytes.length;
        }

        Element next() throws GeneralSecurityException {
            if (position + 2 > bytes.length) {
                throw new GeneralSecurityException("truncated DER");
            }
            final var tag = bytes[position++] & BYTE_MASK;
            var length = bytes[position++] & BYTE_MASK;
            if (length >= LONG_LENGTH) {
                final var octets = length & ~LONG_LENGTH;
                if (octets == 0 || octets > Integer.BYTES || position + octets > bytes.length) {
                    throw new GeneralSecurityException("invalid DER length");
                }
                length = 0;
                for (var i = 0; i < octets; i++) {
                    length = (length << Byte.SIZE) | (bytes[position++] & BYTE_MASK);
                }
            }
            if (length < 0 || position + length > bytes.length) {
                throw new GeneralSecurityException("truncated DER");
            }
            final var element = new Element(tag, position, position + length);
            position += length;
            return element;
        }
    }
}
