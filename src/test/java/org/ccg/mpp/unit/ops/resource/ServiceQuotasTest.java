package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.ScriptOperationHelper;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.resource.ProjectServiceCpu;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class ServiceQuotasTest extends ServiceInstancesFixture {
    private final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private final ProjectServiceCpu serviceCpu = IocContainer.get(ProjectServiceCpu.class);

    private static void setQuotas(Map<String, Long> overrides) throws Exception {
        AdminOperationHelper.updateProjectQuotas(PROJECT, _ -> overrides);
    }

    @AfterEach
    void clearQuotas() throws Exception {
        setQuotas(Map.of());
        serviceCpu.forgetProject(PROJECT);
    }

    @Test
    public void test_the_services_quota_refuses_one_more_instance_of_the_project() throws Exception {
        setQuotas(Map.of("services", 1L));
        save("echoPool", "export function ping() { return 1; }");
        save("otherPool", "export function ping() { return 2; }");
        answer("echoPool", "ping");
        final var refusals = quotas.refusals(ProjectQuota.SERVICES);

        final var refused = failureOf(call("otherPool", "ping"));

        assertEquals(ScriptErrorNames.PROJECT_SERVICE_CAPACITY, refused.getErrorName());
        assertEquals(ErrorCode.PROJECT_SERVICE_QUOTA_EXCEEDED,
                ScriptOperationHelper.errorCodeFor(refused.getErrorName()));
        assertFalse(ErrorCode.PROJECT_SERVICE_QUOTA_EXCEEDED.isRetryable());
        assertEquals(refusals + 1, quotas.refusals(ProjectQuota.SERVICES));
        assertEquals(1, instances().usageOf(PROJECT).instances());
        assertTrue(instances().usageByProject().containsKey(PROJECT));
    }

    @Test
    public void test_each_instance_reserves_its_turn_memory_from_the_project_quota() throws Exception {
        override(ConfigKey.SERVICE_TURN_MAX_MEMORY_BYTES, "8Mb");
        setQuotas(Map.of("serviceMemoryBytes", 12L * 1024 * 1024));
        save("echoPool", "export function ping() { return 1; }");
        save("otherPool", "export function ping() { return 2; }");
        answer("echoPool", "ping");
        assertEquals(8L * 1024 * 1024, instances().usageOf(PROJECT).reservedMemoryBytes());

        final var refused = failureOf(call("otherPool", "ping"));

        assertEquals(ScriptErrorNames.PROJECT_SERVICE_CAPACITY, refused.getErrorName());
        assertTrue(refused.getMessage().contains("serviceMemoryBytes"), refused.getMessage());
    }

    @Test
    public void test_a_project_past_its_cpu_share_is_throttled_and_a_stop_ends_the_wait() throws Exception {
        override(ConfigKey.SERVICE_STOP_TIMEOUT_MS, "200");
        save("spinPool", "export function spin() { let total = 0; for (let i = 0; i < 2000; i++) { total += i; } "
                + "return total; }");
        answer("spinPool", "spin");
        setQuotas(Map.of("serviceInstructionsPerSecond", 1L));
        await(() -> serviceCpu.totalsByProject().get(PROJECT).instructions() > 0L, "the answered turn's charge");

        final var throttled = call("spinPool", "spin");
        await(() -> serviceCpu.totalsByProject().get(PROJECT).throttledTurns() > 0L, "a throttled turn");
        assertEquals(1L, serviceCpu.totalsByProject().get(PROJECT).throttledTurns());
        assertTrue(serviceCpu.recentPerSecond(PROJECT) > 0L);
        assertFalse(throttled.isDone());

        instances().stopAll(WAIT_SECONDS * 1_000L);

        try {
            throttled.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException stopped) {
            assertNotNull(stopped.getCause());
        }
        assertTrue(throttled.isDone());
    }

    @Test
    public void test_a_throttled_service_still_runs_its_stop_hook() throws Exception {
        override(ConfigKey.SERVICE_STOP_TIMEOUT_MS, "2000");
        save("stopPool", """
                import db from "db";
                export function spin() { let total = 0; for (let i = 0; i < 2000; i++) { total += i; } return total; }
                export function stop() { db.save("%s", "%s", { _id: "stopped" }); }
                """.formatted(PROJECT, TestGlobals.COLL));
        answer("stopPool", "spin");
        setQuotas(Map.of("serviceInstructionsPerSecond", 1L));

        instances().retire(PROJECT, "stopPool");

        await(ServiceQuotasTest::stopHookWrote, "the throttled stop() hook never ran");
    }

    private static boolean stopHookWrote() {
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = ProjectHostBindings.of(null, project, null, ProjectHostBindings.limitsFromConfiguration(),
                null);
        final var result = new SimpleJs().run("""
                import db from "db";
                return db.findById("%s", "%s", "stopped") !== null;
                """.formatted(PROJECT, TestGlobals.COLL), host);
        assertFalse(result.isError(), result::getErrorMessage);
        return result.getValue().asJsonBoolean().getValue();
    }
}
