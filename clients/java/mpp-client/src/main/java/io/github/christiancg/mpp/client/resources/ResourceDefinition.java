package io.github.christiancg.mpp.client.resources;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

public final class ResourceDefinition {
    private final String name;
    private final ResourceKind kind;
    private final Object value;
    private final String source;
    private final Duration idleTimeout;
    private final Duration callTimeout;
    private final Integer maxPendingCalls;
    private final String description;
    private final Boolean enabled;
    private final Long ifVersion;

    private ResourceDefinition(Builder builder) {
        name = builder.name;
        kind = builder.kind;
        value = builder.value;
        source = builder.source;
        idleTimeout = builder.idleTimeout;
        callTimeout = builder.callTimeout;
        maxPendingCalls = builder.maxPendingCalls;
        description = builder.description;
        enabled = builder.enabled;
        ifVersion = builder.ifVersion;
    }

    public static Builder config(String name, Object value) {
        return new Builder(name, ResourceKind.CONFIG, Objects.requireNonNull(value, "value"), null);
    }

    public static Builder secret(String name, Object value) {
        return new Builder(name, ResourceKind.SECRET, Objects.requireNonNull(value, "value"), null);
    }

    public static Builder secret(String name) {
        return new Builder(name, ResourceKind.SECRET, null, null);
    }

    public static Builder service(String name, String source) {
        return new Builder(name, ResourceKind.SERVICE, null, Objects.requireNonNull(source, "source"));
    }

    public String name() {
        return name;
    }

    public ResourceKind kind() {
        return kind;
    }

    public Optional<Object> value() {
        return Optional.ofNullable(value);
    }

    public Optional<String> source() {
        return Optional.ofNullable(source);
    }

    public Optional<Duration> idleTimeout() {
        return Optional.ofNullable(idleTimeout);
    }

    public Optional<Duration> callTimeout() {
        return Optional.ofNullable(callTimeout);
    }

    public OptionalInt maxPendingCalls() {
        return maxPendingCalls == null ? OptionalInt.empty() : OptionalInt.of(maxPendingCalls);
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
        private final ResourceKind kind;
        private final Object value;
        private final String source;
        private Duration idleTimeout;
        private Duration callTimeout;
        private Integer maxPendingCalls;
        private String description;
        private Boolean enabled;
        private Long ifVersion;

        private Builder(String name, ResourceKind kind, Object value, String source) {
            this.name = Objects.requireNonNull(name, "name");
            this.kind = kind;
            this.value = value;
            this.source = source;
        }

        public Builder idleTimeout(Duration idleTimeout) {
            this.idleTimeout = Objects.requireNonNull(idleTimeout, "idleTimeout");
            return this;
        }

        public Builder callTimeout(Duration callTimeout) {
            this.callTimeout = Objects.requireNonNull(callTimeout, "callTimeout");
            return this;
        }

        public Builder maxPendingCalls(int maxPendingCalls) {
            this.maxPendingCalls = maxPendingCalls;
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

        public ResourceDefinition build() {
            if (kind != ResourceKind.SERVICE
                    && (idleTimeout != null || callTimeout != null || maxPendingCalls != null)) {
                throw new IllegalArgumentException(
                        "only a service resource takes service options, not a " + kind.wireName());
            }
            return new ResourceDefinition(this);
        }
    }
}
