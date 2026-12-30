package io.github.christiancg.mpp.client.files;

import java.util.Objects;
import java.util.Optional;

public record FileWriteOptions(FileWriteMode mode, boolean createParents, Optional<String> ifVersion) {
    public static final String ABSENT = "0";

    public FileWriteOptions {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(ifVersion, "ifVersion");
    }

    public static FileWriteOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private FileWriteMode mode = FileWriteMode.REPLACE;
        private boolean createParents = true;
        private String ifVersion;

        private Builder() {
        }

        public Builder mode(FileWriteMode mode) {
            this.mode = Objects.requireNonNull(mode, "mode");
            return this;
        }

        public Builder createParents(boolean createParents) {
            this.createParents = createParents;
            return this;
        }

        public Builder ifVersion(String version) {
            this.ifVersion = Objects.requireNonNull(version, "version");
            return this;
        }

        public Builder ifAbsent() {
            return ifVersion(ABSENT);
        }

        public FileWriteOptions build() {
            return new FileWriteOptions(mode, createParents, Optional.ofNullable(ifVersion));
        }
    }
}
