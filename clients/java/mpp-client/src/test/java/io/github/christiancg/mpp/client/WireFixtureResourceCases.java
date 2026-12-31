package io.github.christiancg.mpp.client;

import io.github.christiancg.mpp.client.resources.ResourceDefinition;
import io.github.christiancg.mpp.client.resources.ServiceOptions;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class WireFixtureResourceCases {
    private WireFixtureResourceCases() {
    }

    static void add(Map<String, Consumer<Recorder>> cases) {
        cases.put("scripting.save_resource_config", r -> r.shop.resources().save(
                ResourceDefinition.config("featureFlags", Document.of("beta", true)).description("flags").build()));
        cases.put("scripting.save_resource_secret",
                r -> r.shop.resources().save(ResourceDefinition.secret("stripeKey", "sk_live_123").build()));
        cases.put("scripting.save_resource_service",
                r -> r.shop.resources()
                        .save(ResourceDefinition
                                .service("pgPool", "export async function query(sql, params) { return [sql, params]; }")
                                .description("Postgres pool").options(ServiceOptions.builder().idleTimeoutMs(300_000)
                                        .callTimeoutMs(5_000).maxPendingCalls(256).build())
                                .ifVersion(3).enabled(true).build()));
        cases.put("scripting.delete_resource", r -> r.shop.resources().delete("pgPool"));
        cases.put("scripting.list_resources", r -> r.shop.resources().list(List.of("pgPool"), true));
        cases.put("scripting.list_resources_default", r -> r.shop.resources().list());
    }
}
