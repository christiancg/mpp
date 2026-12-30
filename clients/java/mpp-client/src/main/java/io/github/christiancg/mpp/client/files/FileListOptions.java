package io.github.christiancg.mpp.client.files;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public record FileListOptions(boolean recursive, OptionalInt pageSize, Optional<String> after) {
    public static final int MAX_PAGE_SIZE = 10_000;

    public FileListOptions {
        Objects.requireNonNull(pageSize, "pageSize");
        Objects.requireNonNull(after, "after");
        if (pageSize.isPresent() && (pageSize.getAsInt() < 1 || pageSize.getAsInt() > MAX_PAGE_SIZE)) {
            throw new IllegalArgumentException(
                    "pageSize must be between 1 and " + MAX_PAGE_SIZE + ": " + pageSize.getAsInt());
        }
    }

    public static FileListOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean recursive;
        private Integer pageSize;
        private String after;

        private Builder() {
        }

        public Builder recursive(boolean recursive) {
            this.recursive = recursive;
            return this;
        }

        public Builder pageSize(int pageSize) {
            this.pageSize = pageSize;
            return this;
        }

        public Builder after(String path) {
            this.after = Objects.requireNonNull(path, "path");
            return this;
        }

        public FileListOptions build() {
            return new FileListOptions(recursive, pageSize == null ? OptionalInt.empty() : OptionalInt.of(pageSize),
                    Optional.ofNullable(after));
        }
    }
}
