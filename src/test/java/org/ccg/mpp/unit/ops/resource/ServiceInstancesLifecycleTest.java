package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.Test;

public class ServiceInstancesLifecycleTest extends ServiceInstancesFixture {
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ServiceLifecycleHolder hooks = IocContainer.get(ServiceLifecycleHolder.class);

    @Test
    public void test_an_idle_instance_is_stopped_by_the_sweep_and_restarts_on_the_next_call() throws Exception {
        save("echoPool", "let calls = 0; export function count() { return ++calls; }", "{\"idleTimeoutMs\":1}");
        assertEquals(1.0, answer("echoPool", "count").asJsonNumber().getValue().doubleValue());
        Thread.sleep(20);

        instances().sweepIdle();

        assertEquals(0, instances().running());
        assertEquals("STOPPED", echoPoolState());
        assertEquals(1.0, answer("echoPool", "count").asJsonNumber().getValue().doubleValue(),
                "a new instance starts with fresh state");
    }

    @Test
    public void test_a_re_save_retires_the_instance_and_the_next_call_runs_the_new_source() throws Exception {
        save("echoPool", "export function version() { return 1; }");
        assertEquals(1.0, answer("echoPool", "version").asJsonNumber().getValue().doubleValue());

        save("echoPool", "export function version() { return 2; }");

        assertEquals(2.0, answer("echoPool", "version").asJsonNumber().getValue().doubleValue());
        assertEquals(1, instances().running());
    }

    @Test
    public void test_a_call_in_flight_at_a_re_save_finishes_on_the_old_instance_while_new_calls_run_the_new_one()
            throws Exception {
        save("echoPool", """
                export function slow() { return new Promise((resolve) => setTimeout(() => resolve("v1"), 500)); }
                """);
        answer("echoPool", "slow");
        final var inFlight = call("echoPool", "slow");

        save("echoPool", """
                export function slow() { return "v2"; }
                """);

        assertEquals("v2", answer("echoPool", "slow").asJsonString().getValue());
        assertFalse(inFlight.isDone(), "the old instance is still draining its call");
        assertEquals("v1", inFlight.get(WAIT_SECONDS, TimeUnit.SECONDS).asJsonString().getValue());
    }

    @Test
    public void test_delete_and_a_project_drop_drain_for_the_stop_timeout_then_reject_what_is_left() throws Exception {
        override(ConfigKey.SERVICE_STOP_TIMEOUT_MS, "300");
        final var source = "export function ping() { return 1; } export function never() { return new Promise(() => {}); }";
        save("echoPool", source);
        save("otherPool", source);
        answer("echoPool", "ping");
        answer("otherPool", "ping");
        final var deleted = call("echoPool", "never");
        final var dropped = call("otherPool", "never");
        final var started = System.nanoTime();

        ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "echoPool"), ResourceFixtures.ADMIN);
        hooks.retireProject(PROJECT);

        assertEquals("resources: service 'echoPool' stopped", failureOf(deleted).getMessage());
        assertEquals("resources: service 'otherPool' stopped", failureOf(dropped).getMessage());
        assertTrue(System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(250),
                "calls in flight get the stop timeout to finish");
        assertEquals(0, instances().running());
    }

    @Test
    public void test_stop_runs_the_stop_hook_and_a_hung_hook_is_cut_short() throws Exception {
        save("echoPool", """
                export function stop() { return new Promise(() => {}); }
                export function ping() { return 1; }
                """);
        answer("echoPool", "ping");
        final var started = System.nanoTime();

        instances().stopAll(WAIT_SECONDS * 1_000L);

        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(10), "a hung stop() held the shutdown");
        assertEquals(0, instances().running());
    }

    @Test
    public void test_a_service_outliving_the_shutdown_budget_is_cancelled_and_its_timer_stops_writing()
            throws Exception {
        override(ConfigKey.SERVICE_STOP_TIMEOUT_MS, "30000");
        save("tickPool", """
                import db from "db";
                let n = 0;
                export function start() {
                    setInterval(() => { n++; db.save("%s", "%s", { _id: "tick", n }); }, 10);
                }
                export function stop() { return new Promise(() => {}); }
                export function ping() { return n; }
                """.formatted(PROJECT, TestGlobals.COLL));
        answer("tickPool", "ping");
        await(() -> ticks() > 0, "the service timer never wrote");
        final var started = System.nanoTime();

        instances().stopAll(200);

        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5), "the shutdown budget was not kept");
        final var settled = ticks();
        Thread.sleep(300);
        assertEquals(settled, ticks(), "the cancelled service kept writing after stopAll returned");
        assertEquals("resources: service 'tickPool' stopped", failureOf(call("tickPool", "ping")).getMessage());
    }

    private static double ticks() {
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = ProjectHostBindings.of(null, project, null, ProjectHostBindings.limitsFromConfiguration(),
                null);
        final var result = new SimpleJs().run("""
                import db from "db";
                const tick = db.findById("%s", "%s", "tick");
                return tick ? tick.n : 0;
                """.formatted(PROJECT, TestGlobals.COLL), host);
        assertFalse(result.isError(), result::getErrorMessage);
        return result.getValue().asJsonNumber().getValue().doubleValue();
    }

    @Test
    public void test_a_definer_who_lost_run_disables_the_service() throws Exception {
        save("echoPool", "export function ping() { return 1; }", null, "ghost_definer");

        final var refused = failureOf(call("echoPool", "ping"));

        assertTrue(refused.getMessage().contains("definer 'ghost_definer' no longer exists"), refused.getMessage());
        await(() -> !resources.get(PROJECT, "echoPool").isEnabled(), "the service should be disabled");
        assertEquals("resources: no resource 'echoPool'", failureOf(call("echoPool", "ping")).getMessage());
    }

    @Test
    public void test_a_cancelled_caller_stops_waiting_and_the_service_keeps_serving() throws Exception {
        save("echoPool", """
                export function slow() { return new Promise((resolve) => setTimeout(() => resolve(1), 1500)); }
                export function ping() { return "pong"; }
                """);
        final var cancelled = new AtomicBoolean();
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = ProjectHostBindings.of(null, project, null, ProjectHostBindings.limitsFromConfiguration(),
                cancelled::get);
        assertEquals("pong", new SimpleJs().run("""
                import resources from "resources";
                return await resources.get("echoPool").ping();
                """, host).getValue().asJsonString().getValue(),
                "the engine and the instance are warm before the clock");
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            cancelled.set(true);
        });
        final var started = System.nanoTime();

        final var result = new SimpleJs().run("""
                import resources from "resources";
                return await resources.get("echoPool").slow();
                """, host);

        assertEquals(ScriptErrorNames.CANCELLED, result.getErrorName());
        assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(1200));
        assertEquals("pong", answer("echoPool", "ping").asJsonString().getValue());
        assertFalse(echoPoolState().isEmpty());
    }

    @Test
    public void test_bytes_cross_to_the_service_and_back_as_bytes() {
        save("bytesPool", """
                export function inspect(data) {
                    return { isBuffer: Buffer.isBuffer(data), hex: data.toString("hex"), echoed: data };
                }
                """);
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = ProjectHostBindings.of(null, project, null, ProjectHostBindings.limitsFromConfiguration(),
                null);

        final var result = new SimpleJs().run("""
                import resources from "resources";
                const seen = await resources.get("bytesPool").inspect(new Uint8Array([0, 1, 127, 128, 255]));
                return [seen.isBuffer, seen.hex, Buffer.isBuffer(seen.echoed), seen.echoed.toString("hex")].join("|");
                """, host);

        assertFalse(result.isError(), result::getErrorMessage);
        assertEquals("true|00017f80ff|true|00017f80ff", result.getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_db_transaction_is_refused_in_a_service() throws Exception {
        save("echoPool", """
                import db from "db";
                export function tx() {
                    try { db.transaction(() => 1); return "ran"; } catch (e) { return e.message; }
                }
                """);

        assertEquals("db.transaction is not available in a service",
                answer("echoPool", "tx").asJsonString().getValue());
    }
}
