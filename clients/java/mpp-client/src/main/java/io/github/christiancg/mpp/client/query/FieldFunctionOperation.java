package io.github.christiancg.mpp.client.query;

import java.util.Objects;

public record FieldFunctionOperation(FieldFunction function, String field) implements MidOperation {
    public FieldFunctionOperation {
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(field, "field");
    }
}
