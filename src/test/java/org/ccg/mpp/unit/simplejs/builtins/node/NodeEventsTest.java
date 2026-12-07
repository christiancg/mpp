package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeEventsTest {
    @Test
    public void test_listeners_run_in_order_with_their_arguments_and_once_fires_a_single_time() {
        assertRun("[\"first:1:2\",\"once\",\"second\",\"first:3:4\",\"second\",2,true,false]", """
                import EventEmitter from "events";
                const out = [];
                const emitter = new EventEmitter();
                emitter.on("x", (a, b) => out.push(`first:${a}:${b}`));
                emitter.once("x", () => out.push("once"));
                emitter.addListener("x", () => out.push("second"));
                emitter.emit("x", 1, 2);
                emitter.emit("x", 3, 4);
                const count = emitter.listenerCount("x");
                const missing = emitter.emit("missing");
                return JSON.stringify([...out, count, emitter.listenerCount("missing") === 0, missing]);
                """);
    }

    @Test
    public void test_prepend_removal_and_introspection() {
        assertRun("[[\"b\",\"a\"],[\"x\",\"y\"],1,0,[],true]", """
                import EventEmitter from "events";
                const out = [];
                const emitter = new EventEmitter();
                const a = () => out.push("a");
                emitter.on("x", a);
                emitter.prependListener("x", () => out.push("b"));
                emitter.on("y", () => {});
                emitter.emit("x");
                const names = emitter.eventNames();
                emitter.off("x", a);
                const left = emitter.listenerCount("x");
                emitter.removeAllListeners("x");
                const onceWrapped = () => {};
                emitter.once("z", onceWrapped);
                const raw = emitter.rawListeners("z")[0].listener === onceWrapped;
                emitter.removeAllListeners();
                return JSON.stringify([out, names, left, emitter.listenerCount("x"), emitter.eventNames(), raw]);
                """);
    }

    @Test
    public void test_an_error_event_without_a_listener_throws_it_and_error_monitor_still_sees_it() {
        assertRun("[\"boom\",\"monitored:boom\",\"monitored:again\",\"handled\"]", """
                import EventEmitter, { errorMonitor } from "events";
                const out = [];
                const emitter = new EventEmitter();
                emitter.on(errorMonitor, (error) => out.push("monitored:" + error.message));
                try { emitter.emit("error", new Error("boom")); } catch (error) { out.unshift(error.message); }
                emitter.on("error", () => out.push("handled"));
                emitter.emit("error", new Error("again"));
                return JSON.stringify(out);
                """);
    }

    @Test
    public void test_listeners_see_the_emitter_as_this_and_subclasses_work() {
        assertRun("[true,\"Job\"]", """
                import EventEmitter from "events";
                class Job extends EventEmitter {}
                const job = new Job();
                let seen;
                job.on("done", function () { seen = this === job; });
                job.emit("done");
                return JSON.stringify([seen, job.constructor.name]);
                """);
    }

    @Test
    public void test_the_static_once_resolves_with_the_event_arguments_and_rejects_on_error() {
        assertRun("[[42,\"x\"],\"bad\"]", """
                import { once, EventEmitter } from "node:events";
                const emitter = new EventEmitter();
                setTimeout(() => emitter.emit("ready", 42, "x"), 0);
                const args = await once(emitter, "ready");
                setTimeout(() => emitter.emit("error", new Error("bad")), 0);
                let failure;
                try { await once(emitter, "never"); } catch (error) { failure = error.message; }
                return JSON.stringify([args, failure]);
                """);
    }

    @Test
    public void test_the_static_on_iterates_events_until_the_loop_breaks() {
        assertRun("[1,2,3]", """
                import { on, EventEmitter } from "events";
                const emitter = new EventEmitter();
                setTimeout(() => { emitter.emit("n", 1); emitter.emit("n", 2); emitter.emit("n", 3); }, 0);
                const seen = [];
                for await (const [value] of on(emitter, "n")) {
                    seen.push(value);
                    if (value === 3) {
                        break;
                    }
                }
                return JSON.stringify(seen);
                """);
    }

    @Test
    public void test_max_listeners_defaults_and_overrides() {
        assertRun("[10,1,10]", """
                import EventEmitter from "events";
                const emitter = new EventEmitter();
                const before = emitter.getMaxListeners();
                emitter.setMaxListeners(1);
                emitter.on("x", () => {});
                emitter.on("x", () => {});
                return JSON.stringify([before, emitter.getMaxListeners(), EventEmitter.defaultMaxListeners]);
                """);
    }
}
