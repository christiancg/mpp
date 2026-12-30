package io.github.christiancg.mpp.client.resources;

import java.time.Instant;
import java.util.Optional;

public record ServiceInstanceInfo(String state, Optional<Instant> startedAt, long pendingCalls,
        Optional<String> lastError) {
}
