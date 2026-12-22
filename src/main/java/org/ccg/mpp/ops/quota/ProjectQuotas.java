package org.ccg.mpp.ops.quota;

import java.util.EnumMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.atomic.LongAdder;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;

public class ProjectQuotas {
    private static final Cache cache = IocContainer.get(Cache.class);
    private final Configuration configuration = Configuration.getInstance();
    private final Map<ProjectQuota, LongAdder> refusals = new EnumMap<>(ProjectQuota.class);

    public ProjectQuotas() {
        for (final var quota : ProjectQuota.values()) {
            refusals.put(quota, new LongAdder());
        }
    }

    public OptionalLong reached(String projectName, ProjectQuota quota, long used) {
        final var limit = limitOf(projectName, quota);
        if (quota.isUnlimited(limit) || used < limit) {
            return OptionalLong.empty();
        }
        countRefusal(quota);
        return OptionalLong.of(limit);
    }

    public void countRefusal(ProjectQuota quota) {
        refusals.get(quota).increment();
    }

    public long refusals(ProjectQuota quota) {
        return refusals.get(quota).sum();
    }

    public long limitOf(String projectName, ProjectQuota quota) {
        final var override = overrideOf(projectName, quota);
        return override.isPresent() ? override.getAsLong() : defaultOf(quota);
    }

    public OptionalLong overrideOf(String projectName, ProjectQuota quota) {
        if (projectName == null) {
            return OptionalLong.empty();
        }
        final var entry = cache.getAdminProjectEntry(projectName);
        final var value = entry == null ? null : entry.getQuotas().get(quota.wireName());
        return value == null ? OptionalLong.empty() : OptionalLong.of(value);
    }

    public long defaultOf(ProjectQuota quota) {
        final var key = quota.defaultKey();
        return switch (key.type()) {
            case INT -> configuration.intValue(key);
            case SIZE -> configuration.sizeValue(key);
            default -> configuration.longValue(key);
        };
    }

    public boolean isOverridden(String projectName, ProjectQuota quota) {
        return overrideOf(projectName, quota).isPresent();
    }
}
