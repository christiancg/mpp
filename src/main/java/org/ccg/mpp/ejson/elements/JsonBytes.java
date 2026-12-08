package org.ccg.mpp.ejson.elements;

import java.util.Base64;

public final class JsonBytes extends JsonString {
    private final byte[] bytes;
    private String encoded;

    public JsonBytes(byte[] bytes) {
        super(null);
        this.bytes = bytes;
    }

    @Override
    protected String get() {
        if (encoded == null) {
            encoded = Base64.getEncoder().encodeToString(bytes);
        }
        return encoded;
    }

    public byte[] bytes() {
        return bytes;
    }
}
