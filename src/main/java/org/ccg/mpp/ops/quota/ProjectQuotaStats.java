package org.ccg.mpp.ops.quota;

import java.util.OptionalLong;
import java.util.function.Function;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

public final class ProjectQuotaStats {
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);

    private ProjectQuotaStats() {
    }

    public static JsonObject limitsOf(String projectName) {
        return describe(projectName, null);
    }

    public static JsonObject describe(String projectName, Function<ProjectQuota, OptionalLong> used) {
        final var described = new JsonObject();
        for (final var quota : ProjectQuota.values()) {
            final var limit = quotas.limitOf(projectName, quota);
            final var entry = new JsonObject();
            entry.add("limit", new JsonNumber(limit));
            entry.add("unlimited", JsonBoolean.of(quota.isUnlimited(limit)));
            entry.add("overridden", JsonBoolean.of(quotas.isOverridden(projectName, quota)));
            if (used != null) {
                used.apply(quota).ifPresent(value -> entry.add("used", new JsonNumber(value)));
            }
            described.add(quota.wireName(), entry);
        }
        return described;
    }
}
