import assert from "assert";
import util from "util";
import args from "args";

export default (natives) => {
    const { MockTracker, requireTests } = createMockTools(natives);
    let runner;

    function testRunner() {
        requireTests();
        if (runner === undefined) {
            runner = createTestRunner({ natives, assert, inspect: util.inspect, args, MockTracker });
            natives.register(runner.runAll);
        }
        return runner;
    }

    function registration(kind, modifier) {
        return function (...input) {
            const active = testRunner();
            const { name, options, fn } = active.parseTestArguments(input);
            if (modifier !== undefined) {
                options[modifier] = options[modifier] || true;
            }
            return active.add(kind, name, options, fn, active.callSiteLine());
        };
    }

    function withModifiers(kind) {
        const register = registration(kind);
        register.skip = registration(kind, "skip");
        register.todo = registration(kind, "todo");
        register.only = registration(kind, "only");
        return register;
    }

    function hook(type) {
        return (fn, options) => testRunner().addHook(type, fn, options);
    }

    const test = withModifiers("test");
    const describe = withModifiers("suite");
    test.test = test;
    test.it = test;
    test.describe = describe;
    test.suite = describe;
    test.before = hook("before");
    test.after = hook("after");
    test.beforeEach = hook("beforeEach");
    test.afterEach = hook("afterEach");
    test.mock = new MockTracker();
    return test;
};
