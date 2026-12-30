package io.github.christiancg.mpp.client.quotas;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;

public final class ProjectQuotaChanges {
    private static final ProjectQuotaChanges EMPTY = new ProjectQuotaChanges(Map.of());

    private final Map<ProjectQuota, OptionalLong> changes;

    private ProjectQuotaChanges(Map<ProjectQuota, OptionalLong> changes) {
        this.changes = changes;
    }

    public static ProjectQuotaChanges create() {
        return EMPTY;
    }

    public ProjectQuotaChanges set(ProjectQuota quota, long limit) {
        if (limit < 0) {
            throw new IllegalArgumentException(quota + " must not be negative: " + limit);
        }
        final var all = without(quota);
        all.put(quota, OptionalLong.of(limit));
        return new ProjectQuotaChanges(Collections.unmodifiableMap(all));
    }

    public ProjectQuotaChanges reset(ProjectQuota quota) {
        final var all = without(quota);
        all.put(quota, OptionalLong.empty());
        return new ProjectQuotaChanges(Collections.unmodifiableMap(all));
    }

    public Map<ProjectQuota, OptionalLong> changes() {
        return changes;
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }

    private Map<ProjectQuota, OptionalLong> without(ProjectQuota quota) {
        final var all = new LinkedHashMap<>(changes);
        all.remove(Objects.requireNonNull(quota, "quota"));
        return all;
    }
}
