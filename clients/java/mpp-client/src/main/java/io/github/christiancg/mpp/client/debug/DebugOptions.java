package io.github.christiancg.mpp.client.debug;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class DebugOptions {
    private static final DebugOptions DEFAULTS = builder().build();

    private final List<DebugRunKind> kinds;
    private final Boolean pauseOnThrow;

    private DebugOptions(Builder builder) {
        this.kinds = List.copyOf(builder.kinds);
        this.pauseOnThrow = builder.pauseOnThrow;
    }

    public static DebugOptions defaults() {
        return DEFAULTS;
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<DebugRunKind> kinds() {
        return kinds;
    }

    public Optional<Boolean> pauseOnThrow() {
        return Optional.ofNullable(pauseOnThrow);
    }

    public static final class Builder {
        private final Set<DebugRunKind> kinds = new LinkedHashSet<>();
        private Boolean pauseOnThrow;

        private Builder() {
        }

        public Builder kinds(DebugRunKind... kinds) {
            for (final var kind : kinds) {
                this.kinds.add(Objects.requireNonNull(kind, "kind"));
            }
            return this;
        }

        public Builder pauseOnThrow(boolean pauseOnThrow) {
            this.pauseOnThrow = pauseOnThrow;
            return this;
        }

        public DebugOptions build() {
            return new DebugOptions(this);
        }
    }
}
