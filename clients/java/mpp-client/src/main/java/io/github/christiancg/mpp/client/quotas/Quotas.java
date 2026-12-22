package io.github.christiancg.mpp.client.quotas;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;

public final class Quotas {
    private static final Quotas EMPTY = new Quotas(Map.of());

    private final Map<Quota, OptionalLong> changes;

    private Quotas(Map<Quota, OptionalLong> changes) {
        this.changes = changes;
    }

    public static Quotas create() {
        return EMPTY;
    }

    public Quotas set(Quota quota, long limit) {
        if (limit < 0) {
            throw new IllegalArgumentException(quota + " must not be negative: " + limit);
        }
        final var all = without(quota);
        all.put(quota, OptionalLong.of(limit));
        return new Quotas(Collections.unmodifiableMap(all));
    }

    public Quotas reset(Quota quota) {
        final var all = without(quota);
        all.put(quota, OptionalLong.empty());
        return new Quotas(Collections.unmodifiableMap(all));
    }

    public Map<Quota, OptionalLong> changes() {
        return changes;
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }

    private Map<Quota, OptionalLong> without(Quota quota) {
        final var all = new LinkedHashMap<>(changes);
        all.remove(Objects.requireNonNull(quota, "quota"));
        return all;
    }
}
