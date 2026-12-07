package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class StreamEngineFixesTest {
    private static String run(String source) {
        final var result = new SimpleJs().run(source, SimpleHostBindings.empty());
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_deferred_globals_behave_like_ordinary_global_properties() {
        assertEquals("[\"function\",true,false,true,\"undefined\",\"replaced\",\"function\",5]",
                run("""
                        const before = typeof ReadableStream;
                        const owned = Object.prototype.hasOwnProperty.call(globalThis, "TransformStream");
                        const descriptor = Object.getOwnPropertyDescriptor(globalThis, "WritableStream");
                        delete globalThis.CountQueuingStrategy;
                        Object.defineProperty(globalThis, "ByteLengthQueuingStrategy", { value: "replaced", configurable: true });
                        function TextEncoderStream() { return 5; }
                        return JSON.stringify([before, owned, descriptor.enumerable, descriptor.writable,
                            typeof CountQueuingStrategy, ByteLengthQueuingStrategy, typeof Blob, TextEncoderStream()]);
                        """));
    }

    @Test
    public void test_structured_clone_transfer_validates_its_list() {
        assertEquals("[\"TypeError\",\"DataCloneError\",\"DataCloneError\",false]", run("""
                const kinds = [];
                const buffer = new ArrayBuffer(2);
                for (const options of [{ transfer: buffer }, { transfer: [{}] }, { transfer: [buffer, buffer] }]) {
                    try { structuredClone(1, options); kinds.push("cloned"); } catch (e) { kinds.push(e.name); }
                }
                kinds.push(buffer.detached);
                return JSON.stringify(kinds);
                """));
    }

    @Test
    public void test_for_await_closes_iterators_and_async_generators_per_the_spec() {
        assertEquals("[\"TypeError\",\"closed-on-throw\",\"generator-finally\",\"swallowed:boom\"]",
                run("""
                        const results = [];
                        const badReturn = { [Symbol.asyncIterator]() { return { next: async () => ({ value: 1, done: false }),
                            return: async () => 42 }; } };
                        try { for await (const x of badReturn) { break; } } catch (e) { results.push(e.name); }
                        let closed = false;
                        const tracked = { [Symbol.asyncIterator]() { return { next: async () => ({ value: 1, done: false }),
                            return: async () => { closed = true; return {}; } }; } };
                        try { for await (const x of tracked) { throw new Error("body"); } } catch (e) { if (closed) results.push("closed-on-throw"); }
                        let cleaned = false;
                        async function* gen() { try { yield 1; yield 2; } finally { cleaned = true; } }
                        try { for await (const x of gen()) { throw new Error("inside"); } } catch (e) { if (cleaned) results.push("generator-finally"); }
                        const throwingReturn = { [Symbol.asyncIterator]() { return { next: async () => ({ value: 1, done: false }),
                            return: () => { throw new Error("return failed"); } }; } };
                        try { for await (const x of throwingReturn) { throw new Error("boom"); } } catch (e) { results.push("swallowed:" + e.message); }
                        return JSON.stringify(results);
                        """));
    }

    @Test
    public void test_bodies_become_streams_and_streams_become_bodies() {
        assertEquals("[\"abc\",true,\"TypeError\",\"tee\",\"tee\",\"ok\",\"TypeError\",null]", run("""
                const out = [];
                out.push(await new Response(new Blob(["abc"]).stream()).text());
                const used = new Response("x");
                await used.text();
                out.push(used.bodyUsed);
                try { used.body.getReader(); out.push("reader"); } catch (e) { out.push(e.name); }
                const original = new Request("https://h/", { method: "POST", body: new ReadableStream({ start(c) {
                    c.enqueue(new TextEncoder().encode("tee")); c.close(); } }), duplex: "half" });
                const copy = original.clone();
                out.push(await original.text(), await copy.text());
                out.push(await new Request("https://h/", { method: "POST", body: "ok" }).text());
                try { new Request("https://u:p@h/"); } catch (e) { out.push(e.name); }
                out.push(new Response(null, { status: 204 }).body);
                return JSON.stringify(out);
                """));
    }
}
