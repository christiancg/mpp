package io.github.christiancg.mpp.client.query;

import java.util.Objects;

public record ValueAssignment(String field, Object value) implements FieldAssignment {
    public ValueAssignment {
        Objects.requireNonNull(field, "field");
    }
}
