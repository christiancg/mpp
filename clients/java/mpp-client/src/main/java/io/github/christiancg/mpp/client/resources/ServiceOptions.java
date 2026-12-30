package io.github.christiancg.mpp.client.resources;

import java.util.Objects;
import java.util.OptionalLong;

public record ServiceOptions(OptionalLong idleTimeoutMs, OptionalLong callTimeoutMs, OptionalLong maxPendingCalls) {
    public ServiceOptions {
        Objects.requireNonNull(idleTimeoutMs, "idleTimeoutMs");
        Objects.requireNonNull(callTimeoutMs, "callTimeoutMs");
        Objects.requireNonNull(maxPendingCalls, "maxPendingCalls");
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Long idleTimeoutMs;
        private Long callTimeoutMs;
        private Long maxPendingCalls;

        private Builder() {
        }

        public Builder idleTimeoutMs(long idleTimeoutMs) {
            this.idleTimeoutMs = idleTimeoutMs;
            return this;
        }

        public Builder callTimeoutMs(long callTimeoutMs) {
            this.callTimeoutMs = callTimeoutMs;
            return this;
        }

        public Builder maxPendingCalls(long maxPendingCalls) {
            this.maxPendingCalls = maxPendingCalls;
            return this;
        }

        public ServiceOptions build() {
            return new ServiceOptions(given(idleTimeoutMs), given(callTimeoutMs), given(maxPendingCalls));
        }

        private static OptionalLong given(Long value) {
            return value == null ? OptionalLong.empty() : OptionalLong.of(value);
        }
    }
}
