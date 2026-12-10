import util from "util";

export default (natives) => {
    const { inspect, format } = util;
    const { looselyEqual, isDeepEqual, isDeepStrictEqual, isPartialStrictEqual } = createComparisons(natives);
    const AssertionError = createAssertionError(inspect);
    const NO_EXCEPTION = {};

    function received(value) {
        if (value == null) {
            return ` Received ${value}`;
        }
        if (typeof value === "function") {
            return ` Received function ${value.name}`;
        }
        if (typeof value === "object") {
            return value.constructor?.name ? ` Received an instance of ${value.constructor.name}`
                : ` Received ${inspect(value, { depth: -1 })}`;
        }
        let shown = inspect(value, { colors: false });
        if (shown.length > 28) {
            shown = `${shown.slice(0, 25)}...`;
        }
        return ` Received type ${typeof value} (${shown})`;
    }

    function codedError(Type, code, message) {
        const error = new Type(message);
        error.code = code;
        return error;
    }

    function invalidArgType(name, expected, value) {
        return codedError(TypeError, "ERR_INVALID_ARG_TYPE", `The "${name}" argument must be ${expected}.${
            received(value)}`);
    }

    function ambiguous(name, reason) {
        return codedError(TypeError, "ERR_AMBIGUOUS_ARGUMENT", `The "${name}" argument is ambiguous. ${reason}`);
    }

    function requireBoth(count) {
        if (count < 2) {
            throw codedError(TypeError, "ERR_MISSING_ARGS", 'The "actual" and "expected" arguments must be specified');
        }
    }

    function isError(value) {
        return value instanceof Error || util.types.isNativeError(value);
    }

    function resolveMessage(parts, actual, expected) {
        if (parts.length === 0) {
            return undefined;
        }
        const [first] = parts;
        if (typeof first === "string") {
            return parts.length > 1 ? format(...parts) : first;
        }
        if (isError(first)) {
            if (parts.length > 1) {
                throw ambiguous("message", `The error message was passed as error object "${
                    Error.prototype.toString.call(first)}" has trailing arguments that would be ignored.`);
            }
            throw first;
        }
        if (typeof first === "function") {
            if (parts.length > 1) {
                throw ambiguous("message", `The error message with function "${first.name || "anonymous"
                }" has trailing arguments that would be ignored.`);
            }
            try {
                const message = first(actual, expected);
                return typeof message === "string" ? message : undefined;
            } catch {
                return undefined;
            }
        }
        throw invalidArgType("message", "of type string or function", first);
    }

    function innerFail({ actual, expected, message, operator, generatedMessage }) {
        const error = new AssertionError({ actual, expected, operator,
            message: resolveMessage(message, actual, expected) });
        if (generatedMessage !== undefined) {
            error.generatedMessage = generatedMessage;
        }
        throw error;
    }

    function innerOk(args) {
        if (args[0]) {
            return;
        }
        let generatedMessage = false;
        let message;
        if (args.length === 0) {
            generatedMessage = true;
            message = ["No value argument passed to `assert.ok()`"];
        } else if (args.length === 1 || args[1] == null) {
            generatedMessage = true;
            message = [];
        } else {
            message = args.slice(1);
        }
        innerFail({ actual: args[0], expected: true, message, operator: "==", generatedMessage });
    }

    function assert(...args) {
        innerOk(args);
    }

    function ok(...args) {
        innerOk(args);
    }

    function fail(message) {
        if (isError(message)) {
            throw message;
        }
        const error = new AssertionError({ operator: "fail", message: message === undefined ? "Failed" : message });
        if (message === undefined) {
            error.generatedMessage = true;
        }
        throw error;
    }

    function comparison(name, operator, failsWhen) {
        return {
            [name](actual, expected, ...message) {
                requireBoth(arguments.length);
                if (failsWhen(actual, expected)) {
                    innerFail({ actual, expected, message, operator });
                }
            },
        }[name];
    }

    const equal = comparison("equal", "==", (a, b) => !looselyEqual(a, b));
    const notEqual = comparison("notEqual", "!=", looselyEqual);
    const deepEqual = comparison("deepEqual", "deepEqual", (a, b) => !isDeepEqual(a, b));
    const notDeepEqual = comparison("notDeepEqual", "notDeepEqual", (a, b) => isDeepEqual(a, b));
    const deepStrictEqual = comparison("deepStrictEqual", "deepStrictEqual", (a, b) => !isDeepStrictEqual(a, b));
    const notDeepStrictEqual = comparison("notDeepStrictEqual", "notDeepStrictEqual",
        (a, b) => isDeepStrictEqual(a, b));
    const strictEqual = comparison("strictEqual", "strictEqual", (a, b) => !Object.is(a, b));
    const notStrictEqual = comparison("notStrictEqual", "notStrictEqual", (a, b) => Object.is(a, b));
    const partialDeepStrictEqual = comparison("partialDeepStrictEqual", "partialDeepStrictEqual",
        (a, b) => !isPartialStrictEqual(a, b));

    class Comparison {
        constructor(object, keys, actual) {
            for (const key of keys) {
                if (key in object) {
                    this[key] = actual !== undefined && typeof actual[key] === "string"
                        && util.types.isRegExp(object[key]) && object[key].exec(actual[key]) !== null
                        ? actual[key] : object[key];
                }
            }
        }
    }

    function compareExceptionKey(actual, expected, key, message, keys, operator) {
        if (key in actual && isDeepStrictEqual(actual[key], expected[key])) {
            return;
        }
        if (!message) {
            const error = new AssertionError({ actual: new Comparison(actual, keys),
                expected: new Comparison(expected, keys, actual), operator: "deepStrictEqual" });
            error.actual = actual;
            error.expected = expected;
            error.operator = operator;
            throw error;
        }
        innerFail({ actual, expected, message: [message], operator });
    }

    function matchesObject(actual, expected, message, operator) {
        if (typeof actual !== "object" || actual === null) {
            const error = new AssertionError({ actual, expected, message, operator: "deepStrictEqual" });
            error.operator = operator;
            throw error;
        }
        const keys = Object.keys(expected);
        if (expected instanceof Error) {
            keys.push("name", "message");
        } else if (keys.length === 0) {
            throw codedError(TypeError, "ERR_INVALID_ARG_VALUE",
                `The argument 'error' may not be an empty object. Received ${inspect(expected)}`);
        }
        for (const key of keys) {
            if (typeof actual[key] === "string" && util.types.isRegExp(expected[key])
                && expected[key].exec(actual[key]) !== null) {
                continue;
            }
            compareExceptionKey(actual, expected, key, message, keys, operator);
        }
    }

    function errorMismatch(actual, expected, message) {
        if (util.types.isRegExp(expected)) {
            const text = String(actual);
            if (expected.exec(text) !== null) {
                return null;
            }
            return message || `The input did not match the regular expression ${inspect(expected)}. Input:\n\n${
                inspect(text)}\n`;
        }
        if (expected.prototype !== undefined && actual instanceof expected) {
            return null;
        }
        if (Error.isPrototypeOf(expected)) {
            if (message) {
                return message;
            }
            let text = `The error is expected to be an instance of "${expected.name}". Received `;
            if (isError(actual)) {
                const name = actual.constructor?.name || actual.name;
                text += expected.name === name ? "an error with identical name but a different prototype."
                    : `"${name}"`;
                if (actual.message) {
                    text += `\n\nError message:\n\n${actual.message}`;
                }
            } else {
                text += `"${inspect(actual, { depth: -1 })}"`;
            }
            return text;
        }
        const result = Reflect.apply(expected, {}, [actual]);
        if (result === true) {
            return null;
        }
        if (message) {
            return message;
        }
        let text = `The ${expected.name ? `"${expected.name}" ` : ""}validation function is expected to return "true". Received ${
            inspect(result)}`;
        if (isError(actual)) {
            text += `\n\nCaught error:\n\n${actual}`;
        }
        return text;
    }

    function expectedException(actual, expected, message, operator) {
        if (typeof expected !== "function" && !util.types.isRegExp(expected)) {
            matchesObject(actual, expected, message, operator);
            return;
        }
        const mismatch = errorMismatch(actual, expected, message);
        if (mismatch !== null) {
            const error = new AssertionError({ actual, expected, message: mismatch, operator });
            error.generatedMessage = !message;
            throw error;
        }
    }

    function expectsError(operator, actual, args) {
        let [error, message] = args;
        if (typeof error === "string") {
            if (args.length === 2) {
                throw invalidArgType("error", "of type function or an instance of Error, RegExp, or Object", error);
            }
            if (typeof actual === "object" && actual !== null) {
                if (actual.message === error) {
                    throw ambiguous("error/message",
                        `The error message "${actual.message}" is identical to the message.`);
                }
            } else if (actual === error) {
                throw ambiguous("error/message", `The error "${actual}" is identical to the message.`);
            }
            message = error;
            error = undefined;
        } else if (error != null && typeof error !== "object" && typeof error !== "function") {
            throw invalidArgType("error", "of type function or an instance of Error, RegExp, or Object", error);
        }
        if (actual === NO_EXCEPTION) {
            const name = error?.name;
            const details = `${name ? ` (${name})` : ""}${message ? `: ${message}` : "."}`;
            const kind = operator === "rejects" ? "rejection" : "exception";
            innerFail({ actual: undefined, expected: error, operator, message: [`Missing expected ${kind}${details}`],
                generatedMessage: false });
        }
        if (error) {
            expectedException(actual, error, message, operator);
        }
    }

    function hasMatchingError(actual, expected) {
        if (typeof expected !== "function") {
            if (util.types.isRegExp(expected)) {
                return expected.exec(String(actual)) !== null;
            }
            throw invalidArgType("expected", "of type function or an instance of RegExp", expected);
        }
        if (expected.prototype !== undefined && actual instanceof expected) {
            return true;
        }
        if (Error.isPrototypeOf(expected)) {
            return false;
        }
        return Reflect.apply(expected, {}, [actual]) === true;
    }

    function expectsNoError(operator, actual, args) {
        if (actual === NO_EXCEPTION) {
            return;
        }
        let [error, message] = args;
        if (typeof error === "string") {
            message = error;
            error = undefined;
        }
        if (!error || hasMatchingError(actual, error)) {
            const kind = operator === "doesNotReject" ? "rejection" : "exception";
            innerFail({ actual, expected: error, operator, generatedMessage: false,
                message: [`Got unwanted ${kind}${message ? `: ${message}` : "."}\nActual message: "${actual?.message}"`] });
        }
        throw actual;
    }

    function getActual(fn) {
        if (typeof fn !== "function") {
            throw invalidArgType("fn", "of type function", fn);
        }
        try {
            fn();
        } catch (error) {
            return error;
        }
        return NO_EXCEPTION;
    }

    function isThenable(value) {
        return util.types.isPromise(value) || (value !== null && typeof value === "object"
            && typeof value.then === "function" && typeof value.catch === "function");
    }

    async function waitForActual(promiseFn) {
        let pending;
        if (typeof promiseFn === "function") {
            pending = promiseFn();
            if (!isThenable(pending)) {
                throw codedError(TypeError, "ERR_INVALID_RETURN_VALUE",
                    `Expected instance of Promise to be returned from the "promiseFn" function but got ${
                        received(pending).slice(" Received ".length)}.`);
            }
        } else if (isThenable(promiseFn)) {
            pending = promiseFn;
        } else {
            throw invalidArgType("promiseFn", "of type function or an instance of Promise", promiseFn);
        }
        try {
            await pending;
        } catch (error) {
            return error;
        }
        return NO_EXCEPTION;
    }

    function throws(fn, ...args) {
        expectsError("throws", getActual(fn), args);
    }

    async function rejects(promiseFn, ...args) {
        expectsError("rejects", await waitForActual(promiseFn), args);
    }

    function doesNotThrow(fn, ...args) {
        expectsNoError("doesNotThrow", getActual(fn), args);
    }

    async function doesNotReject(fn, ...args) {
        expectsNoError("doesNotReject", await waitForActual(fn), args);
    }

    function ifError(error) {
        if (error === null || error === undefined) {
            return;
        }
        let message = "ifError got unwanted exception: ";
        if (typeof error === "object" && typeof error.message === "string") {
            message += error.message.length === 0 && error.constructor ? error.constructor.name : error.message;
        } else {
            message += inspect(error);
        }
        const wrapped = new AssertionError({ actual: error, expected: null, operator: "ifError", message });
        wrapped.generatedMessage = false;
        throw wrapped;
    }

    function internalMatch(string, regexp, message, operator) {
        if (!util.types.isRegExp(regexp)) {
            throw invalidArgType("regexp", "an instance of RegExp", regexp);
        }
        const wanted = operator === "match";
        if (typeof string === "string" && (regexp.exec(string) !== null) === wanted) {
            return;
        }
        const generatedMessage = message.length === 0;
        const parts = generatedMessage ? [typeof string !== "string"
            ? `The "string" argument must be of type string. Received type ${typeof string} (${inspect(string)})`
            : `${wanted ? "The input did not match the regular expression "
                : "The input was expected to not match the regular expression "}${inspect(regexp)}. Input:\n\n${
                inspect(string)}\n`] : message;
        innerFail({ actual: string, expected: regexp, message: parts, operator, generatedMessage });
    }

    function match(string, regexp, ...message) {
        internalMatch(string, regexp, message, "match");
    }

    function doesNotMatch(string, regexp, ...message) {
        internalMatch(string, regexp, message, "doesNotMatch");
    }

    const members = { ok, fail, equal, notEqual, deepEqual, notDeepEqual, deepStrictEqual, notDeepStrictEqual,
        strictEqual, notStrictEqual, partialDeepStrictEqual, match, doesNotMatch, throws, rejects, doesNotThrow,
        doesNotReject, ifError };
    assert.AssertionError = AssertionError;
    Object.assign(assert, members);
    function strict(...args) {
        innerOk(args);
    }
    Object.assign(strict, assert, { equal: strictEqual, deepEqual: deepStrictEqual, notEqual: notStrictEqual,
        notDeepEqual: notDeepStrictEqual });
    strict.strict = strict;
    assert.strict = strict;
    return assert;
};
