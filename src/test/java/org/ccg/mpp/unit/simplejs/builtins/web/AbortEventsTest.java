package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class AbortEventsTest {

    @Test
    public void test_event_targets_dispatch_to_listeners_in_order() {
        assertEquals("fn:ping,object:ping,once:ping|fn:ping,object:ping|false|true|42", text("""
                const target = new EventTarget();
                const log = [];
                const fn = (e) => log.push("fn:" + e.type);
                target.addEventListener("ping", fn);
                target.addEventListener("ping", fn);
                target.addEventListener("ping", { handleEvent(e) { log.push("object:" + e.type); } });
                target.addEventListener("ping", (e) => log.push("once:" + e.type), { once: true });
                target.dispatchEvent(new Event("ping"));
                const first = log.join();
                log.length = 0;
                target.dispatchEvent(new Event("ping"));
                const cancelable = new Event("go", { cancelable: true });
                target.addEventListener("go", (e) => e.preventDefault());
                const notPrevented = target.dispatchEvent(cancelable);
                let detail = 0;
                target.addEventListener("custom", (e) => { detail = e.detail; });
                target.dispatchEvent(new CustomEvent("custom", { detail: 42 }));
                return [first, log.join(), notPrevented, cancelable.defaultPrevented, detail].join("|");
                """));
        assertEquals("a|true", text("""
                const target = new EventTarget();
                const log = [];
                target.addEventListener("x", (e) => { log.push("a"); e.stopImmediatePropagation(); });
                target.addEventListener("x", () => log.push("b"));
                const event = new Event("x");
                target.dispatchEvent(event);
                const removed = () => log.push("removed");
                target.addEventListener("y", removed);
                target.removeEventListener("y", removed);
                target.dispatchEvent(new Event("y"));
                return [log.join(), event.target === target].join("|");
                """));
    }

    @Test
    public void test_dom_exceptions_are_errors_with_a_name_and_a_code() {
        assertEquals("AbortError|stop|20|true|AbortError: stop|0|Error", text("""
                const e = new DOMException("stop", "AbortError");
                const plain = new DOMException();
                return [e.name, e.message, e.code, e instanceof Error, String(e), plain.code, plain.name].join("|");
                """));
    }

    @Test
    public void test_abort_controllers_signal_once_with_a_reason() {
        assertEquals("AbortError|true|1|1|custom|true|AbortError",
                text("""
                        const controller = new AbortController();
                        const signal = controller.signal;
                        let listened = 0;
                        let handled = 0;
                        signal.addEventListener("abort", () => listened++);
                        signal.onabort = () => handled++;
                        controller.abort();
                        controller.abort();
                        let thrown = "";
                        try { signal.throwIfAborted(); } catch (e) { thrown = e.name; }
                        const custom = AbortSignal.abort("custom");
                        const any = AbortSignal.any([new AbortController().signal, AbortSignal.abort()]);
                        return [signal.reason.name, signal.aborted, listened, handled, custom.reason, any.aborted, thrown].join("|");
                        """));
        assertEquals("TypeError: Illegal constructor: use new AbortController().signal", error("new AbortSignal()"));
    }

    @Test
    public void test_timeout_signals_abort_with_a_timeout_error() {
        assertEquals("TimeoutError|true|late",
                text("""
                        const signal = AbortSignal.timeout(20);
                        const reason = await new Promise((resolve) => signal.addEventListener("abort", () => resolve(signal.reason)));
                        const controller = new AbortController();
                        const combined = AbortSignal.any([controller.signal, AbortSignal.timeout(100000)]);
                        setTimeout(() => controller.abort("late"), 5);
                        await new Promise((resolve) => combined.onabort = resolve);
                        return [reason.name, combined.aborted, combined.reason].join("|");
                        """));
    }

    @Test
    public void test_a_returned_promise_waits_for_a_timeout_signal_but_a_pending_one_does_not_hold_the_run() {
        assertEquals("fired", text("""
                return new Promise((resolve) => AbortSignal.timeout(10).onabort = () => resolve("fired"));
                """));
        final var started = System.nanoTime();
        assertEquals("done", text("""
                AbortSignal.timeout(60000).onabort = () => {};
                return "done";
                """));
        assertTrue(System.nanoTime() - started < 5_000_000_000L);
    }
}
