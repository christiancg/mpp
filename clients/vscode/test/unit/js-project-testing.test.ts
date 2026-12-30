import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { JS_CONFIG_FILE, prepareJsProject } from "../../src/core/js-project.js";
import { COMPILING_TIMEOUT_MS, DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";

let root: string;

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-test-"));
    await prepareJsProject(root, DECLARATIONS_FOLDER);
    writeProcedure(root, "pricing", "/** @param {number} n */\nexport function quote(n) { return n * 0.9; }\n");
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function check(lines: string[]): string[] {
    mkdirSync(join(root, "tests", "nested"), { recursive: true });
    writeFileSync(join(root, "tests", "nested", "pricing.test.js"), lines.join("\n"));
    return typeErrors(root);
}

describe("test file typings", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("the generated jsconfig covers the tests folder", () => {
        const config = JSON.parse(readFileSync(join(root, JS_CONFIG_FILE), "utf8")) as { include: string[] };
        expect(config.include).toContain("tests/**/*.js");
    });

    test("test, assert and their node: and strict names are typed, with the procedures they test", () => {
        const errors = check([
            'import test, { describe, it, suite, before, afterEach, mock } from "node:test";',
            'import { test as named } from "test";',
            'import assert from "node:assert/strict";',
            'import loose, { deepEqual, AssertionError } from "assert";',
            'import { strictEqual } from "assert/strict";',
            'import nodeAssert from "node:assert";',
            'import { quote } from "procedures/pricing";',
            'import resources from "resources";',
            "before(() => {});",
            "afterEach((context, done) => { done(); });",
            'describe("pricing", () => {',
            '    it("applies the discount", async (t) => {',
            "        t.mock.fetch(() => Response.json({ rate: 0.9 }));",
            "        t.mock.fetch(async () => ({ status: 200, body: { rate: 1 } }));",
            "        const handle = mock.net(async (peer, target) => {",
            "            const buffer = new Uint8Array(16);",
            "            await peer.read(buffer);",
            "            await peer.write(`hello ${target.host}:${target.port} ${target.tls}`);",
            "            peer.close();",
            "        });",
            "        handle.restore();",
            "        mock.net(() => false);",
            '        const pool = t.mock.resource("pgPool", { query: () => [{ total: 2 }] });',
            "        pool.restore();",
            '        mock.resource("pgPassword", "test-password");',
            '        const instance = resources.instantiate("pgPool");',
            "        await instance.query();",
            "        const spy = t.mock.fn((x = 1) => x * 2, { times: 2 });",
            "        spy(3);",
            "        /** @type {number} */",
            "        const calls = spy.mock.callCount();",
            "        const first = spy.mock.calls[0]?.arguments[0];",
            '        const tracked = mock.method(Math, "max");',
            "        tracked.mock.restore();",
            "        assert.equal(quote(100), 90);",
            "        assert.deepStrictEqual({ calls, first }, { calls: 1, first: 3 });",
            '        assert.throws(() => { throw new TypeError("x"); }, TypeError);',
            '        assert.throws(() => 1, /x/, "message");',
            '        await assert.rejects(Promise.reject(new Error()), { message: "x" });',
            '        assert.match("abc", /b/);',
            "        strictEqual(1, 1);",
            "        deepEqual([1], [1]);",
            "        loose.ok(true);",
            "        nodeAssert.strict.notEqual(1, 2);",
            "        t.assert.equal(t.signal.aborted, false);",
            "        t.diagnostic(t.fullName);",
            '        await t.test("sub", (sub) => { sub.skip("later"); });',
            '        if (calls > 5) { throw new AssertionError({ message: "too many", actual: calls }); }',
            "    });",
            '    it.skip("later", () => {});',
            '    it("times out", { timeout: 50 }, (t, done) => { done(); });',
            "});",
            'suite.only("focused", () => {});',
            'test.todo("write it");',
            'named("by name", () => {});',
            "mock.restoreAll();",
            "mock.reset();",
        ]);
        expect(errors).toEqual([]);
    });

    test("wrong use of assert and the mocks is reported", () => {
        const errors = check([
            'import assert from "node:assert";',
            'import { mock, it } from "node:test";',
            "assert.strictEqual(1);",
            "assert.match(1, /x/);",
            "mock.fetch(42);",
            "mock.net((peer) => peer.missing());",
            'mock.resource(1, "x");',
            'it("x", { retries: 2 }, () => {});',
        ]);
        expect(errors.map((error) => error.replace(/^.*?: /, ""))).toEqual([
            "Expected 2-3 arguments, but got 1.",
            "Argument of type 'number' is not assignable to parameter of type 'string'.",
            "Argument of type 'number' is not assignable to parameter of type 'FetchHandler'.",
            "Property 'missing' does not exist on type 'Socket'.",
            "Argument of type 'number' is not assignable to parameter of type 'string'.",
            "Object literal may only specify known properties, and 'retries' does not exist in type 'TestOptions'.",
        ]);
    });
});
