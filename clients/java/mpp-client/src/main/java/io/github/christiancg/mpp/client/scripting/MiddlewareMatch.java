package io.github.christiancg.mpp.client.scripting;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record MiddlewareMatch(List<EntrypointMethod> methods, Optional<String> pathPrefix, List<String> entrypoints,
        List<MiddlewareTarget> targets, List<MiddlewareCriteria> exclude) {
    public MiddlewareMatch {
        methods = List.copyOf(methods);
        Objects.requireNonNull(pathPrefix, "pathPrefix");
        entrypoints = List.copyOf(entrypoints);
        targets = List.copyOf(targets);
        exclude = List.copyOf(exclude);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private List<EntrypointMethod> methods = List.of();
        private String pathPrefix;
        private List<String> entrypoints = List.of();
        private List<MiddlewareTarget> targets = List.of();
        private List<MiddlewareCriteria> exclude = List.of();

        private Builder() {
        }

        public Builder methods(EntrypointMethod... methods) {
            this.methods = List.of(methods);
            return this;
        }

        public Builder pathPrefix(String pathPrefix) {
            this.pathPrefix = Objects.requireNonNull(pathPrefix, "pathPrefix");
            return this;
        }

        public Builder entrypoints(String... entrypoints) {
            this.entrypoints = List.of(entrypoints);
            return this;
        }

        public Builder targets(MiddlewareTarget... targets) {
            this.targets = List.of(targets);
            return this;
        }

        public Builder exclude(MiddlewareCriteria... exclude) {
            this.exclude = List.of(exclude);
            return this;
        }

        public MiddlewareMatch build() {
            return new MiddlewareMatch(methods, Optional.ofNullable(pathPrefix), entrypoints, targets, exclude);
        }
    }
}
