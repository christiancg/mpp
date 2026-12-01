package org.ccg.mpp.ejson.elements;

import java.util.Base64;

public final class JsonBytes extends JsonString {
    private final byte[] bytes;

    public JsonBytes(byte[] bytes) {
        super(null);
        this.bytes = bytes;
    }

    @Override
    protected String get() {
        if (value == null) {
            value = Base64.getEncoder().encodeToString(bytes);
        }
        return value;
    }

    public byte[] bytes() {
        return bytes;
    }
}
