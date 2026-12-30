package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.host.TestReports.entries;
import static org.ccg.mpp.unit.simplejs.host.TestReports.entry;
import static org.ccg.mpp.unit.simplejs.host.TestReports.errorMessage;
import static org.ccg.mpp.unit.simplejs.host.TestReports.number;
import static org.ccg.mpp.unit.simplejs.host.TestReports.report;
import static org.ccg.mpp.unit.simplejs.host.TestReports.requiredText;
import static org.ccg.mpp.unit.simplejs.host.TestReports.status;
import static org.ccg.mpp.unit.simplejs.host.TestReports.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.unit.simplejs.host.TestingHostBindings;
import org.junit.jupiter.api.Test;

public class NodeTestRunnerTest {
    private static final TestingHostBindings HOST = TestingHostBindings.testing();

    private static List<String> names(List<JsonObject> entries) {
        return entries.stream().map(entry -> text(entry, "name")).toList();
    }

    private static List<String> path(JsonObject entry) {
        final var path = new ArrayList<String>();
        for (final var part : entry.get("path").asJsonArray()) {
            path.add(part.asJsonString().getValue());
        }
        return path;
    }

    private static List<Double> logRange(JsonObject entry) {
        final var logs = entry.get("logRange").asJsonArray();
        return List.of(logs.get(0).asJsonNumber().getValue().doubleValue(),
                logs.get(1).asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_report_is_the_result() {
        final var result = HOST.run("""
                import { test } from "node:test";
                import assert from "node:assert/strict";
                test("adds", () => assert.equal(1 + 1, 2));
                test("fails", () => assert.equal(90, 95));
                export default "ignored";
                """);
        final var report = report(result);
        assertEquals(List.of("adds", "fails"), names(entries(result)));
        assertEquals("passed", status(result, "adds"));
        assertEquals("failed", status(result, "fails"));
        final var error = entry(result, "fails").get("error").asJsonObject();
        assertEquals("AssertionError", text(error, "name"));
        assertEquals("ERR_ASSERTION", text(error, "code"));
        assertEquals("strictEqual", text(error, "operator"));
        assertEquals("90", text(error, "actual"));
        assertEquals("95", text(error, "expected"));
        final var stack = requiredText(error, "stack");
        assertTrue(stack.startsWith("AssertionError [ERR_ASSERTION]: "), stack);
        assertTrue(stack.contains("(main"), stack);
        final var summary = report.get("summary").asJsonObject();
        assertEquals(1, number(summary, "passed"));
        assertEquals(1, number(summary, "failed"));
        assertEquals(0, number(summary, "cancelled"));
    }

    @Test
    public void test_no_tests_keeps_the_script_result() {
        final var result = HOST.run("""
                import { mock } from "node:test";
                export default 1;
                """);
        assertEquals(1, result.getValue().asJsonNumber().getValue().intValue());
    }

    @Test
    public void test_body_throw_fails_the_run_without_report() {
        final var result = HOST.run("""
                import { test } from "node:test";
                test("never", () => {});
                throw new Error("broken file");
                """);
        assertTrue(result.isError());
        assertEquals("broken file", result.getErrorMessage());
    }

    @Test
    public void test_suites_hooks_and_order() {
        final var result = HOST.run("""
                import { describe, it, before, after, beforeEach, afterEach, test } from "node:test";
                before(() => console.log("root before"));
                describe("suite", () => {
                    before(() => console.log("before"));
                    beforeEach(() => console.log("beforeEach outer"));
                    afterEach(() => console.log("afterEach outer"));
                    after(() => console.log("after"));
                    it("a", () => console.log("a"));
                    describe("inner", () => {
                        beforeEach(() => console.log("beforeEach inner"));
                        afterEach(() => console.log("afterEach inner"));
                        it("b", (t) => console.log(t.name, t.fullName));
                    });
                });
                test("last", () => {});
                """);
        assertEquals(List.of("a", "b", "last"), names(entries(result)));
        assertEquals(List.of("suite", "inner", "b"), path(entry(result, "b")));
        assertEquals(
                List.of("root before", "before", "beforeEach outer", "a", "afterEach outer", "beforeEach outer",
                        "beforeEach inner", "b suite > inner > b", "afterEach inner", "afterEach outer", "after"),
                result.getLogs());
        assertEquals(List.of(2.0, 5.0), logRange(entry(result, "a")));
        assertEquals(List.of(5.0, 10.0), logRange(entry(result, "b")));
    }

    @Test
    public void test_skip_todo_only_and_options() {
        final var result = HOST.run("""
                import { test, describe, it } from "node:test";
                test.skip("skipped by modifier", () => { throw new Error("ran"); });
                test("skipped by option", { skip: "not today" }, () => { throw new Error("ran"); });
                test("skipped inside", (t) => t.skip("later"));
                test.todo("todo failing", () => { throw new Error("not yet"); });
                test("todo inside", (t) => t.todo());
                """);
        assertEquals("skipped", status(result, "skipped by modifier"));
        assertEquals("not today", text(entry(result, "skipped by option"), "reason"));
        assertEquals("skipped", status(result, "skipped inside"));
        assertEquals("later", text(entry(result, "skipped inside"), "reason"));
        assertEquals("todo", status(result, "todo failing"));
        assertEquals("not yet", errorMessage(result, "todo failing"));
        assertEquals("todo", status(result, "todo inside"));
    }

    @Test
    public void test_only_focuses_the_file() {
        final var result = HOST.run("""
                import { test, describe, it } from "node:test";
                describe("focused", () => {
                    it.only("runs", () => {});
                    it("not focused", () => { throw new Error("ran"); });
                });
                describe.only("whole suite", () => {
                    it("first", () => {});
                    it("second", () => {});
                });
                test("outside focus", () => { throw new Error("ran"); });
                """);
        assertEquals("passed", status(result, "runs"));
        assertEquals("skipped", status(result, "not focused"));
        assertEquals("passed", status(result, "first"));
        assertEquals("passed", status(result, "second"));
        assertEquals("'only' option not set", text(entry(result, "outside focus"), "reason"));
    }

    @Test
    public void test_subtests_through_context() {
        final var result = HOST.run("""
                import { test } from "node:test";
                test("parent", async (t) => {
                    await t.test("child passes", () => {});
                    t.test("child fails", () => { throw new Error("x"); });
                });
                test("global test inside a test", () => {
                    test("nested", () => {});
                });
                """);
        assertEquals(List.of("parent", "child passes", "child fails", "global test inside a test", "nested"),
                names(entries(result)));
        assertEquals("failed", status(result, "parent"));
        assertEquals("1 subtest failed", errorMessage(result, "parent"));
        assertEquals("x", errorMessage(result, "child fails"));
        assertEquals("passed", status(result, "nested"));
        assertEquals(2, entry(result, "nested").get("path").asJsonArray().size());
    }

    @Test
    public void test_callback_style_done() {
        final var result = HOST.run("""
                import { test } from "node:test";
                test("done later", (t, done) => { setTimeout(done, 1); });
                test("done with error", (t, done) => { setTimeout(() => done(new Error("cb")), 1); });
                test("done and promise", async (t, done) => {});
                """);
        assertEquals("passed", status(result, "done later"));
        assertEquals("cb", errorMessage(result, "done with error"));
        assertEquals("passed a callback but also returned a Promise", errorMessage(result, "done and promise"));
    }

    @Test
    public void test_failing_before_cancels_the_suite() {
        final var result = HOST.run("""
                import { describe, it, before, after } from "node:test";
                describe("bad", () => {
                    before(() => { throw new Error("hook"); });
                    after(() => console.log("after still runs"));
                    it("one", () => {});
                    describe("deeper", () => it("two", () => {}));
                });
                describe("throws while building", () => { throw new Error("build"); });
                """);
        assertEquals(List.of("bad", "one", "two", "throws while building"), names(entries(result)));
        assertEquals("hook", errorMessage(result, "bad"));
        assertEquals("cancelled", status(result, "one"));
        assertEquals("cancelled", status(result, "two"));
        assertEquals("test did not finish before its parent and was cancelled", errorMessage(result, "two"));
        assertEquals("build", errorMessage(result, "throws while building"));
        assertEquals(List.of("after still runs"), result.getLogs());
        assertEquals(2, number(report(result).get("summary").asJsonObject(), "cancelled"));
    }

    @Test
    public void test_timeout_fails_the_test_and_aborts_signal() {
        final var result = HOST.run("""
                import { test } from "node:test";
                let reason;
                test("slow", { timeout: 20 }, async (t) => {
                    t.signal.addEventListener("abort", () => { reason = t.signal.reason.message; });
                    await new Promise((resolve) => setTimeout(resolve, 200));
                });
                test("reports the abort", () => { console.log(reason); });
                """);
        assertEquals("test timed out after 20ms", errorMessage(result, "slow"));
        assertEquals("ERR_TEST_FAILURE", text(entry(result, "slow").get("error").asJsonObject(), "code"));
        assertNull(entry(result, "slow").get("error").asJsonObject().get("stack"));
        assertEquals(List.of("test timed out after 20ms"), result.getLogs());
    }

    @Test
    public void test_name_patterns_select() {
        final var result = HOST.withNamePatterns("^pricing > rates > applies$").run("""
                import { describe, it, beforeEach, test } from "node:test";
                describe("pricing", () => {
                    beforeEach(() => console.log("hook"));
                    describe("rates", () => {
                        it("applies", () => {});
                        it("other", () => { throw new Error("ran"); });
                    });
                    it("sibling", () => { throw new Error("ran"); });
                });
                test("top", () => { throw new Error("ran"); });
                """);
        assertEquals(List.of("applies"), names(entries(result)));
        assertEquals(List.of("hook"), result.getLogs());
    }

    @Test
    public void test_name_pattern_on_a_suite_runs_its_tests() {
        final var result = HOST.withNamePatterns("^pricing$").run("""
                import { describe, it, test } from "node:test";
                describe("pricing", () => {
                    it("one", () => {});
                    it("two", () => {});
                });
                test("other", () => {});
                """);
        assertEquals(List.of("one", "two"), names(entries(result)));
    }

    @Test
    public void test_log_ranges_track_emitted_lines() {
        final var limits = TestingHostBindings.defaultLimits(2, 4096);
        final var result = HOST.withLimits(limits).run("""
                import { test } from "node:test";
                test("noisy", () => {
                    for (let index = 0; index < 5; index += 1) {
                        console.log(`line ${index}`);
                    }
                });
                test("quiet", () => console.log("last"));
                """);
        assertEquals(List.of(0.0, 5.0), logRange(entry(result, "noisy")));
        assertEquals(List.of(5.0, 6.0), logRange(entry(result, "quiet")));
        assertEquals(6, number(report(result), "logLinesEmitted"));
        assertEquals(List.of("line 4", "last"), result.getLogs());
    }

    @Test
    public void test_line_is_the_registration_site() {
        final var result = HOST.run("""
                import { test, describe } from "node:test";
                describe("generated", () => {
                    for (const value of [1, 2]) {
                        test(`case ${value}`, () => {});
                    }
                });
                """);
        assertEquals(4, number(entry(result, "case 1"), "line"));
        assertEquals(4, number(entry(result, "case 2"), "line"));
    }

    @Test
    public void test_error_fields_are_inspected_and_cut() {
        final var limits = TestingHostBindings.defaultLimits(1000, 40);
        final var result = HOST.withLimits(limits).run("""
                import { test } from "node:test";
                import assert from "node:assert/strict";
                test("huge", () => assert.deepEqual({ text: "x".repeat(500) }, { text: "y" }));
                test("thrown value", () => { throw { code: 7 }; });
                test("thrown string", () => { throw "plain"; });
                """);
        final var error = entry(result, "huge").get("error").asJsonObject();
        assertEquals(40, requiredText(error, "message").length());
        assertEquals(40, requiredText(error, "actual").length());
        assertEquals("{\n  text: 'y'\n}", text(error, "expected"));
        assertEquals("7", text(entry(result, "thrown value").get("error").asJsonObject(), "code"));
        assertEquals("plain", errorMessage(result, "thrown string"));
    }

    @Test
    public void test_tests_refused_outside_run_script() {
        final var host = HOST.withRunsTests(false);
        for (final var call : List.of("test(\"x\", () => {})", "describe(\"x\", () => {})", "before(() => {})",
                "mock.fetch(() => undefined)", "mock.net(() => undefined)")) {
            final var result = host.run("import { test, describe, before, mock } from \"node:test\";\n" + call);
            assertTrue(result.isError(), call);
            assertEquals("tests run only from RUN_SCRIPT", result.getErrorMessage(), call);
        }
        assertFalse(host.run("import { mock } from \"node:test\";\nreturn mock.fn()();").isError());
    }

    @Test
    public void test_invalid_name_pattern_fails_the_run() {
        final var result = HOST.withNamePatterns("(").run("""
                import { test } from "node:test";
                test("x", () => {});
                """);
        assertTrue(result.isError());
        assertEquals("SyntaxError", result.getErrorName());
    }
}
