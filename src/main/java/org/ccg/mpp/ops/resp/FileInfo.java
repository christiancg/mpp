package org.ccg.mpp.ops.resp;

@SuppressWarnings("ClassCanBeRecord")
public class FileInfo {
    static final int ESTIMATED_JSON_CHARS = 160;
    private final String path;
    private final String kind;
    private final long sizeBytes;
    private final String version;
    private final long updatedAt;

    public FileInfo(String path, String kind, long sizeBytes, String version, long updatedAt) {
        this.path = path;
        this.kind = kind;
        this.sizeBytes = sizeBytes;
        this.version = version;
        this.updatedAt = updatedAt;
    }

    public String getPath() {
        return path;
    }

    public String getKind() {
        return kind;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getVersion() {
        return version;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }
}
