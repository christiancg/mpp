package io.github.christiancg.mpp.client.query;

import java.util.Objects;

public record ComputedAssignment(String field, MidOperation operation) implements FieldAssignment {
    public ComputedAssignment {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(operation, "operation");
    }
}
