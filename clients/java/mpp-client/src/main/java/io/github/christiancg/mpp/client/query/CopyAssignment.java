package io.github.christiancg.mpp.client.query;

import java.util.Objects;

public record CopyAssignment(String field, String fromField) implements FieldAssignment {
    public CopyAssignment {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(fromField, "fromField");
    }
}
