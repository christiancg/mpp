package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.FetchResponse;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.NetworkHostBindings;
import org.junit.jupiter.api.Test;

public class FetchAbortTest {
    private final SimpleJs engine = new SimpleJs();

    private ScriptResult run(String source, NetworkAccess network) {
        return engine.run(source,
                NetworkHostBindings.of(network, new ResourceLimits(-1, 10_000, -1, false, true, List.of("*"), -1, -1)));
    }

    private static String text(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_an_already_aborted_signal_rejects_without_touching_the_network() {
        final var calls = new AtomicInteger();
        final NetworkAccess network = _ -> {
            calls.incrementAndGet();
            return new FetchResponse(200, "OK", Map.of(), "");
        };
        assertEquals("AbortError|gone", text(run("""
                const first = await fetch("https://x/", { signal: AbortSignal.abort() }).catch((e) => e.name);
                const second = await fetch("https://x/", { signal: AbortSignal.abort("gone") }).catch((e) => e);
                return first + "|" + second;
                """, network)));
        assertEquals(0, calls.get());
    }

    @Test
    public void test_aborting_mid_flight_rejects_at_once_and_interrupts_the_request() {
        final var interrupted = new AtomicBoolean();
        final NetworkAccess slow = _ -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException stopped) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            }
            return new FetchResponse(200, "OK", Map.of(), "late");
        };
        final var started = System.nanoTime();
        assertEquals("TimeoutError", text(run(
                "return fetch('https://x/', { signal: AbortSignal.timeout(50) }).then(() => 'answered', (e) => e.name);",
                slow)));
        assertTrue(System.nanoTime() - started < 3_000_000_000L);
        final var deadline = System.nanoTime() + 2_000_000_000L;
        while (!interrupted.get() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(interrupted.get());
    }

    @Test
    public void test_fetch_takes_a_request_and_answers_a_response() {
        final var captured = new FetchRequest[1];
        final NetworkAccess network = request -> {
            captured[0] = request;
            return new FetchResponse(200, "OK", Map.of("Content-Type", "text/plain", "X-Id", "7"), "hello");
        };
        assertEquals("true|7|hello|https://x/items|true|TypeError",
                text(run(
                        """
                                const request = new Request("https://x/items", { method: "PUT", headers: { "X-A": "1" }, body: "data" });
                                const response = await fetch(request);
                                const immutable = (() => { try { response.headers.set("a", "b"); return "mutable"; } catch (e) { return e.name; } })();
                                return [response instanceof Response, response.headers.get("x-id"), await response.text(), response.url,
                                    response.ok, immutable].join("|");
                                """,
                        network)));
        assertEquals("PUT", captured[0].method());
        assertEquals("1", captured[0].headers().get("x-a"));
        assertEquals("text/plain;charset=UTF-8", captured[0].headers().get("content-type"));
        assertEquals("data", new String(captured[0].body(), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    public void test_init_overrides_the_request_and_signal_must_be_an_abort_signal() {
        final var captured = new FetchRequest[1];
        final NetworkAccess network = request -> {
            captured[0] = request;
            return new FetchResponse(200, "OK", Map.of(), "");
        };
        assertEquals("TypeError: fetch: signal must be an AbortSignal", text(run("""
                await fetch(new Request("https://x/a", { method: "POST", body: "a" }), { method: "DELETE",
                    headers: new Headers([["x-b", "2"]]), body: null });
                return fetch("https://x/", { signal: {} }).then(() => "ok", (e) => e.name + ": " + e.message);
                """, network)));
        assertEquals("DELETE", captured[0].method());
        assertEquals("2", captured[0].headers().get("x-b"));
        assertNull(captured[0].body());
    }
}
