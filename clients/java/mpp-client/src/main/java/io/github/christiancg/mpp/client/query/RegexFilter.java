package io.github.christiancg.mpp.client.query;

import java.util.Objects;
import java.util.Optional;

public record RegexFilter(String field, String pattern, Optional<String> flags) implements Filter {
    public RegexFilter {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(flags, "flags");
    }
}
