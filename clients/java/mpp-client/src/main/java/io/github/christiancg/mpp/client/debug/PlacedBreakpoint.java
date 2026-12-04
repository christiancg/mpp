package io.github.christiancg.mpp.client.debug;

import java.util.Optional;

public record PlacedBreakpoint(int id, int line, boolean verified, Optional<String> message) {
}
