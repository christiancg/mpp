package io.github.christiancg.mpp.client.debug;

import java.util.Optional;

public record DebugSource(String module, String source, Optional<String> sourceHash) {
}
