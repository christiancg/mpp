package org.ccg.mpp.simplejs.builtins.web;

record BlobState(byte[] bytes, String type, String name, long lastModified) {
    BlobState named(String fileName, long modified) {
        return new BlobState(bytes, type, fileName, modified);
    }
}
