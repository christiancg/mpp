package io.github.christiancg.mpp.client.debug;

import java.util.Optional;

public record StackFrame(int id, String name, String module, int line, int column, Optional<String> sourceHash) {
}
