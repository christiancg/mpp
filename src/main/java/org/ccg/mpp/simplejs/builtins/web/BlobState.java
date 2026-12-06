package org.ccg.mpp.simplejs.builtins.web;

public final class BlobState {
    final byte[] bytes;
    final String type;
    final String name;
    final long lastModified;

    BlobState(byte[] bytes, String type, String name, long lastModified) {
        this.bytes = bytes;
        this.type = type;
        this.name = name;
        this.lastModified = lastModified;
    }

    public byte[] bytes() {
        return bytes.clone();
    }

    public String type() {
        return type;
    }

    String fileName() {
        return name;
    }

    BlobState named(String fileName, long modified) {
        return new BlobState(bytes, type, fileName, modified);
    }
}
