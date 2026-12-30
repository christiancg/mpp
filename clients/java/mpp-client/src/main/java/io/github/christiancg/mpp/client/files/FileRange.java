package io.github.christiancg.mpp.client.files;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

public record FileRange(String path, String version, long sizeBytes, long offset, byte[] content, boolean eof) {
    public FileRange {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(version, "version");
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    public int length() {
        return content.length;
    }

    public String text() {
        return new String(content, StandardCharsets.UTF_8);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FileRange that && path.equals(that.path) && version.equals(that.version)
                && sizeBytes == that.sizeBytes && offset == that.offset && eof == that.eof
                && Arrays.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(path, version, sizeBytes, offset, Arrays.hashCode(content), eof);
    }
}
