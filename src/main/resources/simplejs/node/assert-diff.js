function createAssertionError(inspect) {
    const READABLE_OPERATORS = {
        deepStrictEqual: "Expected values to be strictly deep-equal:",
        partialDeepStrictEqual: "Expected values to be partially and strictly deep-equal:",
        strictEqual: "Expected values to be strictly equal:",
        strictEqualObject: 'Expected "actual" to be reference-equal to "expected":',
        deepEqual: "Expected values to be loosely deep-equal:",
        notDeepStrictEqual: 'Expected "actual" not to be strictly deep-equal to:',
        notStrictEqual: 'Expected "actual" to be strictly unequal to:',
        notStrictEqualObject: 'Expected "actual" not to be reference-equal to "expected":',
        notDeepEqual: 'Expected "actual" not to be loosely deep-equal to:',
        notIdentical: "Values have same structure but are not reference-equal:",
        notDeepEqualUnequal: "Expected values not to be loosely deep-equal:",
    };
    const MAX_SHORT_LENGTH = 12;
    const MAX_LONG_LENGTH = 512;
    const MAX_TERMINAL_LENGTH = 80;
    const COLLAPSED_LINES = 5;
    const STRUCTURE_LINES = 50;
    const DIFFED_OPERATORS = new Set(["deepStrictEqual", "strictEqual", "partialDeepStrictEqual"]);
    const INSERT = 1;
    const DELETE = -1;
    const KEEP = 0;

    function inspectValue(value) {
        return inspect(value, {
            compact: false, customInspect: false, depth: 1000, maxArrayLength: Infinity, showHidden: false,
            showProxy: false, sorted: true, getters: true,
        });
    }

    function isObjectLike(value) {
        return typeof value === "object" && value !== null;
    }

    function checkOperator(actual, expected, operator) {
        if (operator === "strictEqual" && ((isObjectLike(actual) && isObjectLike(expected))
            || (typeof actual === "function" && typeof expected === "function"))) {
            return "strictEqualObject";
        }
        return operator;
    }

    function linesEqual(actual, expected, commas) {
        return actual === expected || (commas && (`${actual},` === expected || actual === `${expected},`));
    }

    function myersDiff(actual, expected, commas) {
        const max = actual.length + expected.length;
        const frontier = new Int32Array(2 * max + 1);
        const trace = [];
        for (let level = 0; level <= max; level += 1) {
            trace.push(new Int32Array(frontier));
            for (let diagonal = -level; diagonal <= level; diagonal += 2) {
                const offset = diagonal + max;
                let x = diagonal === -level || (diagonal !== level && frontier[offset - 1] < frontier[offset + 1])
                    ? frontier[offset + 1] : frontier[offset - 1] + 1;
                let y = x - diagonal;
                while (x < actual.length && y < expected.length && linesEqual(actual[x], expected[y], commas)) {
                    x += 1;
                    y += 1;
                }
                frontier[offset] = x;
                if (x >= actual.length && y >= expected.length) {
                    return backtrack(trace, actual, expected, commas);
                }
            }
        }
        return [];
    }

    function backtrack(trace, actual, expected, commas) {
        const max = actual.length + expected.length;
        let x = actual.length;
        let y = expected.length;
        const result = [];
        for (let level = trace.length - 1; level >= 0; level -= 1) {
            const frontier = trace[level];
            const diagonal = x - y;
            const offset = diagonal + max;
            const previous = diagonal === -level || (diagonal !== level && frontier[offset - 1] < frontier[offset + 1])
                ? diagonal + 1 : diagonal - 1;
            const previousX = frontier[previous + max];
            const previousY = previousX - previous;
            while (x > previousX && y > previousY) {
                const line = actual[x - 1];
                result.push([KEEP, commas && !line.endsWith(",") ? expected[y - 1] : line]);
                x -= 1;
                y -= 1;
            }
            if (level > 0) {
                result.push(x > previousX ? [INSERT, actual[--x]] : [DELETE, expected[--y]]);
            }
        }
        return result;
    }

    function printDiff(diff) {
        let message = "";
        let skipped = false;
        let kept = 0;
        for (let index = diff.length - 1; index >= 0; index -= 1) {
            const [operation, value] = diff[index];
            const previous = index < diff.length - 1 ? diff[index + 1][0] : null;
            if (previous === KEEP && operation !== previous) {
                if (kept === COLLAPSED_LINES + 1) {
                    message += `  ${diff[index + 1][1]}\n`;
                } else if (kept === COLLAPSED_LINES + 2) {
                    message += `  ${diff[index + 2][1]}\n  ${diff[index + 1][1]}\n`;
                } else if (kept >= COLLAPSED_LINES + 3) {
                    message += `...\n  ${diff[index + 1][1]}\n`;
                    skipped = true;
                }
                kept = 0;
            }
            if (operation === INSERT) {
                message += `+ ${value}\n`;
            } else if (operation === DELETE) {
                message += `- ${value}\n`;
            } else {
                if (kept < COLLAPSED_LINES) {
                    message += `  ${value}\n`;
                }
                kept += 1;
            }
        }
        return { message: `\n${message.trimEnd()}`, skipped };
    }

    function stackedDiff(actual, expected, originalActual, originalExpected) {
        let message = `\n+ ${actual}\n- ${expected}`;
        const strings = typeof originalActual === "string" && typeof originalExpected === "string";
        if (strings && actual.length + expected.length <= MAX_TERMINAL_LENGTH) {
            for (let index = 0; index < actual.length; index += 1) {
                if (actual[index] !== expected[index]) {
                    if (index >= 3) {
                        message += `\n${" ".repeat(index + 2)}^`;
                    }
                    break;
                }
            }
        }
        return { message };
    }

    function simpleDiff(originalActual, actual, originalExpected, expected) {
        let length = actual.length + expected.length;
        if (typeof originalActual === "string") {
            length -= 2;
        }
        if (typeof originalExpected === "string") {
            length -= 2;
        }
        if (length <= MAX_SHORT_LENGTH && (originalActual !== 0 || originalExpected !== 0)) {
            return { message: `${actual} !== ${expected}`, header: "" };
        }
        return stackedDiff(actual, expected, originalActual, originalExpected);
    }

    function createErrDiff(actual, expected, requested, customMessage, diffMode) {
        let operator = checkOperator(actual, expected, requested);
        let skipped = false;
        let message;
        const inspectedActual = inspectValue(actual);
        const inspectedExpected = inspectValue(expected);
        const actualLines = inspectedActual.split("\n");
        const expectedLines = inspectedExpected.split("\n");
        let header = "+ actual - expected";
        const simple = actualLines.length === 1 && expectedLines.length === 1
            && (!isObjectLike(actual) || !isObjectLike(expected));
        if (simple) {
            const diff = simpleDiff(actual, actualLines[0], expected, expectedLines[0]);
            message = diff.message;
            if (diff.header !== undefined) {
                header = diff.header;
            }
        } else if (inspectedActual === inspectedExpected) {
            operator = "notIdentical";
            if (actualLines.length > STRUCTURE_LINES && diffMode !== "full") {
                message = `${actualLines.slice(0, STRUCTURE_LINES).join("\n")}\n...}`;
                skipped = true;
            } else {
                message = actualLines.join("\n");
            }
            header = "";
        } else {
            const printed = printDiff(myersDiff(actualLines, expectedLines, actual != null && typeof actual === "object"));
            message = printed.message;
            skipped = printed.skipped;
        }
        const headline = `${customMessage || READABLE_OPERATORS[operator]}\n${header}`;
        return `${headline}${skipped ? "\n... Skipped lines" : ""}\n${message}\n`;
    }

    function unequalMessage(actual, operator, diffMode) {
        let base = READABLE_OPERATORS[operator];
        const lines = inspectValue(actual).split("\n");
        if (operator === "notStrictEqual" && (isObjectLike(actual) || typeof actual === "function")) {
            base = READABLE_OPERATORS.notStrictEqualObject;
        }
        if (lines.length > STRUCTURE_LINES && diffMode !== "full") {
            lines[46] = "...";
            lines.length = 47;
        }
        if (lines.length === 1) {
            return `${base}${lines[0].length > 5 ? "\n\n" : " "}${lines[0]}`;
        }
        return `${base}\n\n${lines.join("\n")}\n`;
    }

    function comparisonMessage(actual, expected, operator, diffMode) {
        let left = inspectValue(actual);
        let right = inspectValue(expected);
        const known = READABLE_OPERATORS[operator];
        if (operator === "notDeepEqual" && left === right) {
            left = `${known}\n\n${left}`;
            return left.length > 1024 && diffMode !== "full" ? `${left.slice(0, 1021)}...` : left;
        }
        if (left.length > MAX_LONG_LENGTH && diffMode !== "full") {
            left = `${left.slice(0, 509)}...`;
        }
        if (right.length > MAX_LONG_LENGTH && diffMode !== "full") {
            right = `${right.slice(0, 509)}...`;
        }
        if (operator === "deepEqual") {
            return `${known}\n\n${left}\n\nshould loosely deep-equal\n\n${right}`;
        }
        const unequal = READABLE_OPERATORS[`${operator}Unequal`];
        if (unequal) {
            return `${unequal}\n\n${left}\n\nshould not loosely deep-equal\n\n${right}`;
        }
        return `${left} ${operator} ${right}`;
    }

    function generatedMessage(actual, expected, operator, diffMode) {
        if (DIFFED_OPERATORS.has(operator)) {
            return createErrDiff(actual, expected, operator, undefined, diffMode);
        }
        if (operator === "notDeepStrictEqual" || operator === "notStrictEqual") {
            return unequalMessage(actual, operator, diffMode);
        }
        return comparisonMessage(actual, expected, operator, diffMode);
    }

    function isStackedError(value) {
        return isObjectLike(value) && value instanceof Error && typeof value.stack === "string";
    }

    function copyError(source) {
        const copy = new Error(source.message);
        Object.setPrototypeOf(copy, Object.getPrototypeOf(source));
        Object.assign(copy, source);
        Object.defineProperty(copy, "stack", { value: `${source.name}: ${source.message}`, writable: true,
            configurable: true });
        if (Object.prototype.hasOwnProperty.call(source, "cause")) {
            Object.defineProperty(copy, "cause", { value: isStackedError(source.cause) ? copyError(source.cause)
                : source.cause, writable: true, configurable: true });
        }
        return copy;
    }

    function stackFrames(stack) {
        const text = typeof stack === "string" ? stack : "";
        const start = text.indexOf("\n    at ");
        if (start < 0) {
            return "";
        }
        const frames = text.slice(start + 1).split("\n");
        const first = frames.findIndex((frame) => !/node:assert\b|\(native\)$/.test(frame));
        return first < 0 ? "" : `\n${frames.slice(first).join("\n")}`;
    }

    class AssertionError extends Error {
        constructor(options) {
            if (options === null || typeof options !== "object") {
                const error = new TypeError(`The "options" argument must be of type object. Received ${
                    inspect(options)}`);
                error.code = "ERR_INVALID_ARG_TYPE";
                throw error;
            }
            const { message, operator, actual, expected, diff = "simple" } = options;
            let text;
            if (message != null) {
                text = DIFFED_OPERATORS.has(operator)
                    ? createErrDiff(actual, expected, operator, message, diff) : String(message);
            } else if (isStackedError(actual) && isStackedError(expected)) {
                text = generatedMessage(copyError(actual), copyError(expected), operator, diff);
            } else {
                text = generatedMessage(actual, expected, operator, diff);
            }
            super(text);
            this.generatedMessage = !message;
            this.code = "ERR_ASSERTION";
            this.actual = actual;
            this.expected = expected;
            this.operator = operator;
            Object.defineProperty(this, "name", { value: "AssertionError", enumerable: false, writable: true,
                configurable: true });
            Object.defineProperty(this, "stack", { value: `AssertionError [ERR_ASSERTION]: ${text}${
                stackFrames(this.stack)}`, enumerable: false, writable: true, configurable: true });
            this.diff = diff;
        }

        toString() {
            return `${this.name} [${this.code}]: ${this.message}`;
        }
    }

    return AssertionError;
}
