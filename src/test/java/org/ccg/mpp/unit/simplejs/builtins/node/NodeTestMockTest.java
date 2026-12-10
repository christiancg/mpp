package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.host.TestReports.assertAllPassed;

import org.ccg.mpp.unit.simplejs.host.TestingHostBindings;
import org.junit.jupiter.api.Test;

public class NodeTestMockTest {
    private static final TestingHostBindings HOST = TestingHostBindings.testing();

    @Test
    public void test_mock_fn_records_calls_and_results() {
        assertAllPassed(HOST.run("""
                import { test, mock } from "node:test";
                import assert from "node:assert/strict";
                test("calls", () => {
                    const doubled = mock.fn(function double(value) { return value * 2; });
                    assert.equal(doubled.name, "double");
                    assert.equal(doubled.length, 1);
                    assert.equal(doubled(2), 4);
                    const target = { doubled };
                    target.doubled(3);
                    assert.equal(doubled.mock.callCount(), 2);
                    assert.deepEqual(doubled.mock.calls[0].arguments, [2]);
                    assert.equal(doubled.mock.calls[1].result, 6);
                    assert.equal(doubled.mock.calls[1].this, target);
                    assert.equal(doubled.mock.calls[0].target, undefined);
                    doubled.mock.resetCalls();
                    assert.equal(doubled.mock.callCount(), 0);
                });
                test("errors and construction", () => {
                    const failing = mock.fn(() => { throw new Error("no"); });
                    assert.throws(() => failing(), { message: "no" });
                    assert.equal(failing.mock.calls[0].error.message, "no");
                    class Point { constructor(x) { this.x = x; } }
                    const Built = mock.fn(Point);
                    const point = new Built(1);
                    assert.equal(point.x, 1);
                    assert.equal(Built.mock.calls[0].target, Built);
                    assert.equal(Built.mock.calls[0].this, point);
                });
                test("implementations and times", () => {
                    const fn = mock.fn(() => "original", () => "mocked", { times: 2 });
                    assert.deepEqual([fn(), fn(), fn()], ["mocked", "mocked", "original"]);
                    const other = mock.fn(() => "base");
                    other.mock.mockImplementationOnce(() => "once");
                    other.mock.mockImplementationOnce(() => "third", 2);
                    assert.deepEqual([other(), other(), other(), other()], ["once", "base", "third", "base"]);
                    other.mock.mockImplementation(() => "always");
                    assert.equal(other(), "always");
                    other.mock.restore();
                    assert.equal(other(), "base");
                    assert.equal(mock.fn()(), undefined);
                    assert.throws(() => mock.fn(1), { code: "ERR_INVALID_ARG_TYPE" });
                    assert.throws(() => mock.fn(() => 1, { times: 0 }), { code: "ERR_OUT_OF_RANGE" });
                });
                """));
    }

    @Test
    public void test_mock_method_getters_setters_and_restore() {
        assertAllPassed(HOST.run("""
                import { test, mock } from "node:test";
                import assert from "node:assert/strict";
                class Clock {
                    now() { return 1; }
                    get zone() { return "UTC"; }
                    set zone(value) { this.stored = value; }
                }
                test("method on the prototype chain", () => {
                    const clock = new Clock();
                    const now = mock.method(clock, "now", () => 42);
                    assert.equal(clock.now(), 42);
                    assert.equal(now.mock.calls[0].this, clock);
                    now.mock.restore();
                    assert.equal(clock.now(), 1);
                    assert.equal(Object.hasOwn(clock, "now"), false);
                });
                test("own method keeps its descriptor", () => {
                    const service = { call: () => "real" };
                    mock.method(service, "call");
                    assert.equal(service.call(), "real");
                    assert.equal(service.call.mock.callCount(), 1);
                    mock.restoreAll();
                    assert.equal(service.call.mock, undefined);
                });
                test("getter and setter", () => {
                    const clock = new Clock();
                    const zone = mock.getter(clock, "zone", () => "CET");
                    assert.equal(clock.zone, "CET");
                    assert.equal(zone.mock.callCount(), 1);
                    const setter = mock.method(clock, "zone", function (value) { this.stored = value + "!"; },
                        { setter: true });
                    clock.zone = "x";
                    assert.equal(clock.stored, "x!");
                    assert.equal(setter.mock.calls[0].arguments[0], "x");
                    mock.reset();
                    assert.equal(clock.zone, "UTC");
                });
                test("bad targets", () => {
                    assert.throws(() => mock.method(null, "x"), { code: "ERR_INVALID_ARG_TYPE" });
                    assert.throws(() => mock.method({}, "missing"), { code: "ERR_INVALID_ARG_TYPE" });
                    assert.throws(() => mock.method({ value: 1 }, "value"), { code: "ERR_INVALID_ARG_TYPE" });
                });
                """));
    }

    @Test
    public void test_context_mock_is_restored_when_the_test_ends() {
        assertAllPassed(HOST.run("""
                import { test } from "node:test";
                import assert from "node:assert/strict";
                const service = { call: () => "real" };
                test("mocks", (t) => {
                    t.mock.method(service, "call", () => "fake");
                    assert.equal(service.call(), "fake");
                    assert.equal(typeof t.assert.deepStrictEqual, "function");
                });
                test("sees the real one", () => {
                    assert.equal(service.call(), "real");
                });
                """));
    }
}
