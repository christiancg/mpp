package io.github.christiancg.mpp.client.files;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

public final class StaticMountDefinition {
    private final String name;
    private final String pathPrefix;
    private final String directory;
    private final String indexFile;
    private final String fallbackFile;
    private final String cacheControl;
    private final Boolean serveHidden;
    private final String description;
    private final Boolean enabled;
    private final Long ifVersion;

    private StaticMountDefinition(Builder builder) {
        name = builder.name;
        pathPrefix = builder.pathPrefix;
        directory = builder.directory;
        indexFile = builder.indexFile;
        fallbackFile = builder.fallbackFile;
        cacheControl = builder.cacheControl;
        serveHidden = builder.serveHidden;
        description = builder.description;
        enabled = builder.enabled;
        ifVersion = builder.ifVersion;
    }

    public static Builder builder(String name, String pathPrefix, String directory) {
        return new Builder(name, pathPrefix, directory);
    }

    public String name() {
        return name;
    }

    public String pathPrefix() {
        return pathPrefix;
    }

    public String directory() {
        return directory;
    }

    public Optional<String> indexFile() {
        return Optional.ofNullable(indexFile);
    }

    public Optional<String> fallbackFile() {
        return Optional.ofNullable(fallbackFile);
    }

    public Optional<String> cacheControl() {
        return Optional.ofNullable(cacheControl);
    }

    public Optional<Boolean> serveHidden() {
        return Optional.ofNullable(serveHidden);
    }

    public Optional<String> description() {
        return Optional.ofNullable(description);
    }

    public Optional<Boolean> enabled() {
        return Optional.ofNullable(enabled);
    }

    public OptionalLong ifVersion() {
        return ifVersion == null ? OptionalLong.empty() : OptionalLong.of(ifVersion);
    }

    public static final class Builder {
        private final String name;
        private final String pathPrefix;
        private final String directory;
        private String indexFile;
        private String fallbackFile;
        private String cacheControl;
        private Boolean serveHidden;
        private String description;
        private Boolean enabled;
        private Long ifVersion;

        private Builder(String name, String pathPrefix, String directory) {
            this.name = Objects.requireNonNull(name, "name");
            this.pathPrefix = Objects.requireNonNull(pathPrefix, "pathPrefix");
            this.directory = Objects.requireNonNull(directory, "directory");
        }

        public Builder indexFile(String indexFile) {
            this.indexFile = Objects.requireNonNull(indexFile, "indexFile");
            return this;
        }

        public Builder noIndexFile() {
            return indexFile("");
        }

        public Builder fallbackFile(String fallbackFile) {
            this.fallbackFile = Objects.requireNonNull(fallbackFile, "fallbackFile");
            return this;
        }

        public Builder cacheControl(String cacheControl) {
            this.cacheControl = Objects.requireNonNull(cacheControl, "cacheControl");
            return this;
        }

        public Builder serveHidden(boolean serveHidden) {
            this.serveHidden = serveHidden;
            return this;
        }

        public Builder description(String description) {
            this.description = Objects.requireNonNull(description, "description");
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder ifVersion(long version) {
            this.ifVersion = version;
            return this;
        }

        public StaticMountDefinition build() {
            return new StaticMountDefinition(this);
        }
    }
}
