package io.github.christiancg.mpp.client.resources;

import java.util.OptionalLong;

public record ServiceOptions(OptionalLong idleTimeoutMs, OptionalLong callTimeoutMs, OptionalLong maxPendingCalls) {
}
