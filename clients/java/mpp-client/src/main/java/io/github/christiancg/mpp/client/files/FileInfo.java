package io.github.christiancg.mpp.client.files;

import java.time.Instant;
import java.util.Objects;

public record FileInfo(String path, FileKind kind, long sizeBytes, String version, Instant updatedAt) {
    public FileInfo {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
