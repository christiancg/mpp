package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.quotas.ProjectQuota;
import io.github.christiancg.mpp.client.quotas.QuotaLimit;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import tools.jackson.databind.node.ObjectNode;

public final class QuotaReplies {
    private static final String QUOTAS = "quotas";

    private QuotaReplies() {
    }

    public static Map<ProjectQuota, QuotaLimit> of(ObjectNode frame) {
        return limits(ResponseDecoder.document(frame, QUOTAS).orElseGet(Document::empty));
    }

    public static Map<ProjectQuota, QuotaLimit> ofProjectStats(ObjectNode frame, String project) {
        for (final var entry : frame.path("stats").path("projects").values()) {
            if (entry.isObject() && project.equals(entry.path("name").asString(null))) {
                return of((ObjectNode) entry);
            }
        }
        return Map.of();
    }

    private static Map<ProjectQuota, QuotaLimit> limits(Document quotas) {
        final var limits = new EnumMap<ProjectQuota, QuotaLimit>(ProjectQuota.class);
        quotas.fieldNames().forEach(name -> ProjectQuota.fromWireName(name)
                .ifPresent(quota -> quotas.getDocument(name).ifPresent(row -> limits.put(quota, limit(row)))));
        return Collections.unmodifiableMap(limits);
    }

    private static QuotaLimit limit(Document row) {
        return new QuotaLimit(row.getLong("limit").orElse(0), row.getBoolean("unlimited").orElse(false),
                row.getBoolean("overridden").orElse(false), row.getLong("used"));
    }
}
