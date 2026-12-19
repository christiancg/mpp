package io.github.christiancg.mpp.client.query;

import java.util.Objects;
import java.util.Optional;

public record TextFilter(String field, String query, Optional<TextMatch> match, boolean prefix) implements Filter {
    public TextFilter {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(match, "match");
    }
}
