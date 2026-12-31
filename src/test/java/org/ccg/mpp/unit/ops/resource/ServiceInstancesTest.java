package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.ScriptOperationHelper;
import org.ccg.mpp.simplejs.host.ResourceAccessException;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.test.ResourceFixtures;
import org.junit.jupiter.api.Test;

public class ServiceInstancesTest extends ServiceInstancesFixture {
    @Test
    public void test_concurrent_first_calls_start_one_instance() throws Exception {
        save("echoPool", """
                let starts = 0;
                export async function start() { starts++; await new Promise((resolve) => setTimeout(resolve, 50)); }
                export function starts_() { return starts; }
                """);
        final var gate = new CountDownLatch(1);
        final var calls = new ArrayList<CompletableFuture<CompletableFuture<JsonBaseElement>>>();
        for (var i = 0; i < 16; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return call("echoPool", "starts_");
            }, task -> Thread.ofVirtual().start(task)));
        }
        gate.countDown();

        for (final var call : calls) {
            assertEquals(1.0, call.get(WAIT_SECONDS, TimeUnit.SECONDS).get(WAIT_SECONDS, TimeUnit.SECONDS)
                    .asJsonNumber().getValue().doubleValue());
        }
        assertEquals(1, instances().running());
        assertEquals("RUNNING", echoPoolState());
    }

    @Test
    public void test_a_failed_start_rejects_and_stays_failed_until_the_backoff_passes() throws Exception {
        override(ConfigKey.SERVICE_RESTART_BACKOFF_MS, "400");
        ResourceFixtures.save(PROJECT, "svcMode", "CONFIG", "{\"fail\":true}");
        save("echoPool", """
                import resources from "resources";
                export function start() { if (resources.get("svcMode").fail) { throw new Error("no backend"); } }
                export function ping() { return "pong"; }
                """);

        final var first = failureOf(call("echoPool", "ping"));
        assertEquals("resources: service 'echoPool' failed to start: Error: no backend", first.getMessage());
        assertEquals("FAILED", echoPoolState());
        ResourceFixtures.save(PROJECT, "svcMode", "CONFIG", "{\"fail\":false}");
        assertEquals(first.getMessage(), failureOf(call("echoPool", "ping")).getMessage());
        Thread.sleep(500);

        assertEquals("pong", answer("echoPool", "ping").asJsonString().getValue());
        assertEquals("RUNNING", echoPoolState());
    }

    @Test
    public void test_a_start_that_hangs_or_returns_a_value_is_handled() throws Exception {
        override(ConfigKey.SERVICE_START_TIMEOUT_MS, "200");
        save("hangPool", """
                export function start() { return new Promise(() => {}); }
                export function ping() { return 1; }
                """);
        save("plainPool", """
                export function start() { return 42; }
                export function ping() { return 2; }
                """);

        final var hung = failureOf(call("hangPool", "ping"));
        assertTrue(hung.getMessage().contains("start() did not finish within 200ms"), hung.getMessage());
        assertEquals(2.0, answer("plainPool", "ping").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_calls_past_max_pending_calls_are_busy() throws Exception {
        save("echoPool", """
                export function wait(ms) { return new Promise((resolve) => setTimeout(() => resolve(ms), ms)); }
                """, "{\"maxPendingCalls\":2}");
        final var first = call("echoPool", "wait", 300);
        final var second = call("echoPool", "wait", 300);

        assertEquals("resources: service 'echoPool' is busy", failureOf(call("echoPool", "wait", 1)).getMessage());
        first.get(WAIT_SECONDS, TimeUnit.SECONDS);
        second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertEquals(1.0, answer("echoPool", "wait", 1).asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_a_call_past_its_deadline_rejects_and_its_late_result_is_dropped() throws Exception {
        save("echoPool",
                """
                        let finished = 0;
                        export function slow() { return new Promise((resolve) => setTimeout(() => { finished++; resolve(1); }, 300)); }
                        export function finished_() { return finished; }
                        """,
                "{\"callTimeoutMs\":50}");
        final var late = call("echoPool", "slow");

        assertEquals("resources: service call timed out", failureOf(late).getMessage());
        await(() -> {
            try {
                return answer("echoPool", "finished_").asJsonNumber().getValue().intValue() == 1;
            } catch (Exception e) {
                return false;
            }
        }, "the slow call never finished in the service");
        assertTrue(late.isCompletedExceptionally());
        assertEquals(0.0, instances().instanceOf(PROJECT, "echoPool").get("pendingCallCount").asJsonNumber().getValue()
                .doubleValue());
    }

    @Test
    public void test_the_caller_deadline_shortens_the_call() {
        save("echoPool", """
                export function slow() { return new Promise((resolve) => setTimeout(() => resolve(1), 2000)); }
                """);
        final var started = System.nanoTime();
        final var call = instances().call(PROJECT, "echoPool", "slow", array(),
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100));

        assertEquals("resources: service call timed out", failureOf(call).getMessage());
        assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(1500));
    }

    @Test
    public void test_the_node_cap_refuses_a_new_instance_with_an_error_no_client_retries() throws Exception {
        override(ConfigKey.MAX_SERVICES_PER_NODE, "1");
        save("echoPool", "export function ping() { return 1; }");
        save("otherPool", "export function ping() { return 2; }");
        answer("echoPool", "ping");

        final var refused = failureOf(call("otherPool", "ping"));

        assertEquals(ScriptErrorNames.TOO_MANY_SERVICES, refused.getErrorName());
        assertEquals(ErrorCode.TOO_MANY_SERVICES, ScriptOperationHelper.errorCodeFor(refused.getErrorName()));
        assertFalse(ErrorCode.TOO_MANY_SERVICES.isRetryable());
    }

    @Test
    public void test_a_turn_past_its_budget_fails_the_instance_and_rejects_every_pending_call() throws Exception {
        override(ConfigKey.SERVICE_TURN_INSTRUCTION_BUDGET, "200000");
        override(ConfigKey.SERVICE_RESTART_BACKOFF_MS, "0");
        save("echoPool", """
                export function never() { return new Promise(() => {}); }
                export function spin() { for (;;) {} }
                export function ping() { return "pong"; }
                """);
        final var waiting = call("echoPool", "never");
        final var alsoWaiting = call("echoPool", "never");
        final var spinning = call("echoPool", "spin");

        for (final var rejected : new CompletableFuture<?>[]{waiting, alsoWaiting, spinning}) {
            @SuppressWarnings("unchecked")
            final var failure = failureOf((CompletableFuture<JsonBaseElement>) rejected);
            assertTrue(failure.getMessage().startsWith("resources: service 'echoPool' failed: ScriptLimitError"),
                    failure.getMessage());
        }
        assertEquals("FAILED", echoPoolState());
        assertTrue(instances().instanceOf(PROJECT, "echoPool").get("lastError").asJsonString().getValue()
                .startsWith("ScriptLimitError"));
        assertEquals("pong", answer("echoPool", "ping").asJsonString().getValue());
    }

    @Test
    public void test_unknown_functions_lifecycle_hooks_and_disabled_services_are_refused() {
        save("echoPool", "export function start() {} export function stop() {} export function ping() { return 1; }");

        assertEquals("TypeError", failureOf(call("echoPool", "start")).getErrorName());
        assertEquals("TypeError", failureOf(call("echoPool", "stop")).getErrorName());
        assertEquals("resources: no resource 'nopePool'", failureOf(call("nopePool", "ping")).getMessage());
        final var endpoint = instances().open(PROJECT, "echoPool");
        assertNotNull(endpoint);
        assertEquals(java.util.List.of("ping"), endpoint.exports());
        override(ConfigKey.SERVICES_ENABLED, "false");
        assertEquals("resources: services are disabled on this node", failureOf(call("echoPool", "ping")).getMessage());
        assertNull(instances().open(PROJECT, "echoPool"));
    }

    @Test
    public void test_an_unreadable_definition_is_reported_never_treated_as_absent() throws Exception {
        IocContainer.get(FileSystem.class).metadataFiles().writeResource(PROJECT, "brokenPool", "{not json");
        IocContainer.get(ResourceCache.class).remove(PROJECT, "brokenPool");

        final var refused = failureOf(call("brokenPool", "ping"));
        final var opened = assertThrows(ResourceAccessException.class, () -> instances().open(PROJECT, "brokenPool"));

        assertEquals("Error", refused.getErrorName());
        assertEquals("resources: resource 'brokenPool' cannot be read", refused.getMessage());
        assertEquals(refused.getMessage(), opened.getMessage());
        assertEquals(0, instances().running());
    }

    @Test
    public void test_once_stop_all_began_no_instance_starts_until_resumed() throws Exception {
        save("echoPool", "export function ping() { return 1; }");
        save("otherPool", "export function ping() { return 2; }");
        answer("echoPool", "ping");

        instances().stopAll(WAIT_SECONDS * 1_000L);

        assertEquals("resources: service 'echoPool' stopped", failureOf(call("echoPool", "ping")).getMessage());
        assertEquals("resources: service 'otherPool' stopped", failureOf(call("otherPool", "ping")).getMessage());
        assertEquals(0, instances().running());
        instances().resume();
        assertEquals(2.0, answer("otherPool", "ping").asJsonNumber().getValue().doubleValue());
    }
}
