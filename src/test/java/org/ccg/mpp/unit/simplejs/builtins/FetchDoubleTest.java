package org.ccg.mpp.unit.simplejs.builtins;

import static org.ccg.mpp.unit.simplejs.host.TestReports.assertAllPassed;

import org.ccg.mpp.simplejs.host.ResolvedModule;
import org.ccg.mpp.unit.simplejs.host.TestingHostBindings;
import org.junit.jupiter.api.Test;

public class FetchDoubleTest {
    private static final TestingHostBindings HOST = TestingHostBindings.testing();

    @Test
    public void test_handler_answers_and_rejections() {
        assertAllPassed(HOST
                .run("""
                        import { test } from "node:test";
                        import assert from "node:assert/strict";
                        const captured = fetch;
                        test("a response", async (t) => {
                            t.mock.fetch((request) => Response.json({ url: request.url, method: request.method }));
                            const response = await captured("https://api.example.com/x", { method: "POST", body: "hi" });
                            assert.deepEqual(await response.json(), { url: "https://api.example.com/x", method: "POST" });
                        });
                        test("a promise of a plain object", async (t) => {
                            t.mock.fetch(async () => ({ status: 201, headers: { "x-a": "1" }, body: { ok: true } }));
                            const response = await fetch("https://a.example/");
                            assert.equal(response.status, 201);
                            assert.equal(response.headers.get("x-a"), "1");
                            assert.deepEqual(await response.json(), { ok: true });
                        });
                        test("a plain text body", async (t) => {
                            t.mock.fetch(() => ({ body: "text" }));
                            assert.equal(await (await fetch("https://a.example/")).text(), "text");
                        });
                        test("an unanswered request", async (t) => {
                            t.mock.fetch(() => undefined);
                            await assert.rejects(fetch("https://api.example.com/y"),
                                { message: "fetch: no double answered GET https://api.example.com/y" });
                        });
                        test("a wrong answer", async (t) => {
                            t.mock.fetch(() => 5);
                            await assert.rejects(fetch("https://api.example.com/y"), TypeError);
                        });
                        test("a bad init is still a TypeError", async (t) => {
                            t.mock.fetch(() => new Response("x"));
                            await assert.rejects(fetch("https://a.example/", { method: "GET", body: "x" }), TypeError);
                        });
                        test("signal aborts", async (t) => {
                            t.mock.fetch(() => new Promise(() => {}));
                            const controller = new AbortController();
                            const pending = fetch("https://api.example.com/z", { signal: controller.signal });
                            controller.abort();
                            await assert.rejects(pending, { name: "AbortError" });
                        });
                        test("restored after the test", async () => {
                            await assert.rejects(fetch("https://api.example.com/y"), { message: "fetch is not available here" });
                        });
                        test("the last install wins and restoring goes back", async (t) => {
                            const first = t.mock.fetch(() => new Response("first"));
                            const second = t.mock.fetch(() => new Response("second"));
                            assert.equal(await (await fetch("https://e.x/")).text(), "second");
                            second.restore();
                            assert.equal(await (await fetch("https://e.x/")).text(), "first");
                            first.restore();
                            await assert.rejects(fetch("https://e.x/"), { message: "fetch is not available here" });
                        });
                        test("a handler must be a function", (t) => {
                            assert.throws(() => t.mock.fetch("x"), { code: "ERR_INVALID_ARG_TYPE" });
                        });
                        """));
    }

    @Test
    public void test_a_procedure_global_fetch_reaches_the_double() {
        final var host = HOST.withModules(
                (specifier, _) -> "procedures/rates".equals(specifier) ? new ResolvedModule("procedures/rates", """
                        export async function rate() {
                            const response = await fetch("https://rates.example.com/eur");
                            return (await response.json()).rate;
                        }
                        """) : null);
        assertAllPassed(host.run("""
                import { test } from "node:test";
                import assert from "node:assert/strict";
                import { rate } from "procedures/rates";
                test("rate", async (t) => {
                    t.mock.fetch(() => Response.json({ rate: 0.9 }));
                    assert.equal(await rate(), 0.9);
                });
                """));
    }
}
