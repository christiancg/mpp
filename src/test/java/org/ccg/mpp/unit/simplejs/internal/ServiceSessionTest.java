package org.ccg.mpp.unit.simplejs.internal;

import static org.ccg.mpp.unit.simplejs.internal.ServiceHarness.WAIT_SECONDS;
import static org.ccg.mpp.unit.simplejs.internal.ServiceHarness.limits;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.simplejs.host.SecretRedaction;
import org.junit.jupiter.api.Test;

public class ServiceSessionTest {
    private static final long GENEROUS = 10_000_000L;
    private static final long TURN_MILLIS = 5_000L;
    private static final long TURN_MEMORY = 8L << 20;

    private static ScriptCallableException failureOf(CompletableFuture<JsonBaseElement> call) {
        final var thrown = assertThrows(ExecutionException.class, () -> call.get(WAIT_SECONDS, TimeUnit.SECONDS));
        return assertInstanceOf(ScriptCallableException.class, thrown.getCause());
    }

    @Test
    public void test_a_service_serves_calls_until_it_is_ended() throws Exception {
        final var harness = ServiceHarness.start("""
                let total = 0;
                export function add(n) { total += n; return total; }
                export async function later(n) { await null; return n * 2; }
                export const notAFunction = 1;
                """, limits(GENEROUS, TURN_MILLIS, TURN_MEMORY));

        assertEquals(List.of("add", "later"), harness.service().exports());
        assertEquals(2.0, harness.answer("add", 2).asJsonNumber().getValue().doubleValue());
        assertEquals(5.0, harness.answer("add", 3).asJsonNumber().getValue().doubleValue());
        assertEquals(14.0, harness.answer("later", 7).asJsonNumber().getValue().doubleValue());
        final var posted = harness.call("add", 1);
        assertNull(harness.stop());
        assertEquals(6.0, posted.get(WAIT_SECONDS, TimeUnit.SECONDS).asJsonNumber().getValue().doubleValue(),
                "a call posted before the end still runs");
    }

    @Test
    public void test_errors_reach_the_caller_with_their_name_and_message_but_no_stack() throws Exception {
        final var harness = ServiceHarness.start("""
                export function range() { throw new RangeError("pool exhausted"); }
                export async function rejects() { throw new TypeError("bad sql"); }
                export function text() { throw "plain text"; }
                export function cyclic() { const o = {}; o.self = o; return o; }
                export function withFunction() { return { keep: 1, drop() {} }; }
                export function nothing() {}
                """, limits(GENEROUS, TURN_MILLIS, TURN_MEMORY));

        final var range = failureOf(harness.call("range"));
        assertEquals("RangeError", range.getErrorName());
        assertEquals("pool exhausted", range.getMessage());
        assertNull(range.getErrorStack());
        assertEquals("TypeError", failureOf(harness.call("rejects")).getErrorName());
        final var text = failureOf(harness.call("text"));
        assertEquals("Error", text.getErrorName());
        assertEquals("plain text", text.getMessage());
        assertEquals("TypeError", failureOf(harness.call("cyclic")).getErrorName());
        assertEquals("TypeError", failureOf(harness.call("missing")).getErrorName());
        final var kept = harness.answer("withFunction").asJsonObject();
        assertEquals(1.0, kept.get("keep").asJsonNumber().getValue().doubleValue());
        assertFalse(kept.has("drop"));
        assertTrue(harness.answer("nothing").isJsonNull());
        assertNull(harness.stop());
    }

    @Test
    public void test_a_secret_in_an_error_is_masked_before_the_message_is_clipped() throws Exception {
        final var redaction = new SecretRedaction();
        redaction.record("apiKey", ServiceHarness.LEAKED_SECRET);
        final var harness = ServiceHarness.startLeakingASecret(limits(GENEROUS, TURN_MILLIS, TURN_MEMORY), redaction);

        final var leaked = failureOf(harness.call("leak"));
        assertFalse(leaked.getMessage().contains("sk_live"), leaked.getMessage());
        assertTrue(leaked.getMessage().startsWith("charge failed with [secret:"), leaked.getMessage());
        assertNull(harness.stop());
    }

    @Test
    public void test_the_instruction_budget_is_per_turn() throws Exception {
        final var harness = ServiceHarness.start("""
                export function work() { let s = 0; for (let i = 0; i < 2000; i++) { s += i; } return s; }
                export function spin() { for (;;) {} }
                """, limits(200_000, TURN_MILLIS, TURN_MEMORY));

        for (var i = 0; i < 100; i++) {
            assertEquals(1999000.0, harness.answer("work").asJsonNumber().getValue().doubleValue());
        }
        harness.call("spin");
        assertEquals(ScriptErrorNames.LIMIT, harness.awaitFailure().getErrorName());
    }

    @Test
    public void test_the_time_budget_is_per_turn() throws Exception {
        final var harness = ServiceHarness.start("""
                export function pause(ms) { const until = Date.now() + ms; while (Date.now() < until) {} return ms; }
                """, limits(-1, 300, TURN_MEMORY));

        for (var i = 0; i < 6; i++) {
            harness.answer("pause", 100);
        }
        harness.call("pause", 5_000);
        assertEquals(ScriptErrorNames.TIMEOUT, harness.awaitFailure().getErrorName());
    }

    @Test
    public void test_the_memory_budget_is_per_turn() throws Exception {
        final var harness = ServiceHarness.start("""
                export function fill(n) { return "x".repeat(n).length; }
                """, limits(GENEROUS, TURN_MILLIS, 1L << 20));

        for (var i = 0; i < 20; i++) {
            harness.answer("fill", 200_000);
        }
        harness.call("fill", 4_000_000);
        assertEquals(ScriptErrorNames.MEMORY, harness.awaitFailure().getErrorName());
    }

    @Test
    public void test_a_hundred_thousand_calls_fit_a_small_budget_because_settled_work_is_pruned() throws Exception {
        final var harness = ServiceHarness.start("""
                let calls = 0;
                export function ping(n) { calls++; return n; }
                export async function later(n) { await null; calls++; return n; }
                export function count() { return calls; }
                """, limits(GENEROUS, TURN_MILLIS, 256L << 10));

        for (var batch = 0; batch < 100; batch++) {
            final var answers = new ArrayList<CompletableFuture<JsonBaseElement>>();
            for (var i = 0; i < 1_000; i++) {
                answers.add(harness.call(batch % 10 == 0 ? "later" : "ping", i));
            }
            for (final var answer : answers) {
                answer.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        }

        assertEquals(100_000.0, harness.answer("count").asJsonNumber().getValue().doubleValue());
        assertNull(harness.stop());
    }

    @Test
    public void test_cleared_timers_still_queued_count_against_the_turn_memory() throws Exception {
        final var harness = ServiceHarness.start("""
                export function watch() { const t = setTimeout(() => {}, 3600000); clearTimeout(t); return 1; }
                """, limits(GENEROUS, TURN_MILLIS, 256L << 10));

        for (var i = 0; i < 5_000; i++) {
            harness.call("watch");
        }

        assertEquals(ScriptErrorNames.MEMORY, harness.awaitFailure().getErrorName());
    }

    @Test
    public void test_timers_keep_firing_between_calls_and_a_module_interval_does_not_block_the_open() throws Exception {
        final var harness = ServiceHarness.start("""
                let ticks = 0;
                setInterval(() => { ticks++; }, 5);
                export function ticks_() { return ticks; }
                export function later(ms) { return new Promise((resolve) => setTimeout(() => resolve(ms), ms)); }
                """, limits(GENEROUS, TURN_MILLIS, TURN_MEMORY));

        assertEquals(30.0, harness.answer("later", 30).asJsonNumber().getValue().doubleValue());
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (harness.answer("ticks_").asJsonNumber().getValue().intValue() < 5 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(harness.answer("ticks_").asJsonNumber().getValue().intValue() >= 5);
        assertNull(harness.stop());
    }

    @Test
    public void test_a_broken_module_fails_the_open_with_its_error() {
        final var failure = assertThrows(ScriptCallableException.class, () -> ServiceHarness
                .start("throw new Error('no config');", limits(GENEROUS, TURN_MILLIS, TURN_MEMORY)));
        assertEquals("no config", failure.getMessage());
    }

    @Test
    public void test_cancelling_ends_an_idle_loop() throws Exception {
        final var harness = ServiceHarness.start("export function ok() { return 1; }",
                limits(GENEROUS, TURN_MILLIS, TURN_MEMORY));
        harness.answer("ok");

        harness.cancel();

        assertEquals(ScriptErrorNames.CANCELLED, harness.awaitFailure().getErrorName());
    }

    @Test
    public void test_unhandled_rejections_are_reported_when_the_turn_ends() throws Exception {
        final var harness = ServiceHarness.start("""
                export function forget() { Promise.reject(new Error("lost")); return 1; }
                """, limits(GENEROUS, TURN_MILLIS, TURN_MEMORY));

        harness.answer("forget");
        assertNull(harness.stop());

        assertFalse(harness.console().isEmpty());
        assertTrue(harness.console().getFirst().startsWith("UnhandledPromiseRejection"), harness.console()::toString);
    }
}
