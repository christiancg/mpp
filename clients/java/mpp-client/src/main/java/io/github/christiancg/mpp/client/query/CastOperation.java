package io.github.christiancg.mpp.client.query;

import io.github.christiancg.mpp.client.values.CustomType;
import java.util.Objects;

public record CastOperation(String field, CastType type, CustomType customType) implements MidOperation {
    public CastOperation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(type, "type");
        if (type == CastType.CUSTOM && customType == null) {
            throw new IllegalArgumentException("a CUSTOM cast names its custom type");
        }
        if (type != CastType.CUSTOM && customType != null) {
            throw new IllegalArgumentException("only a CUSTOM cast names a custom type");
        }
    }
}
