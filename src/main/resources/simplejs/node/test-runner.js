function createTestRunner({ natives, assert, inspect, args, MockTracker }) {
    const SEPARATOR = " > ";
    const NOT_ONLY = "'only' option not set";
    const CANCELLED = "test did not finish before its parent and was cancelled";
    const patterns = namePatterns(args?.testNamePatterns);
    const entries = [];
    const runnerErrors = new WeakSet();
    const root = createNode("suite", "<root>", null, {}, undefined, 0);
    let current = root;

    function namePatterns(value) {
        if (value === undefined || value === null) {
            return [];
        }
        return (Array.isArray(value) ? value : [value]).map((source) => new RegExp(String(source)));
    }

    function createNode(kind, name, parent, options, fn, line) {
        let resolveFinished;
        const finished = new Promise((resolve) => {
            resolveFinished = resolve;
        });
        return {
            kind, name, parent, options, fn, line, finished, resolveFinished,
            path: parent === null ? [] : [...parent.path, name],
            children: [],
            hooks: { before: [], after: [], beforeEach: [], afterEach: [] },
            chain: undefined,
            hookError: undefined,
            buildError: undefined,
            build: undefined,
        };
    }

    function fullName(node) {
        return node.path.join(SEPARATOR);
    }

    function add(kind, name, options, fn, line) {
        const parent = current;
        const node = createNode(kind, name, parent, options, fn, line);
        if (parent.kind === "test") {
            return scheduleSubtest(parent, node);
        }
        parent.children.push(node);
        if (kind === "suite") {
            buildSuite(node);
        }
        return parent === root ? node.finished : Promise.resolve();
    }

    function addHook(type, fn, options) {
        if (typeof fn !== "function") {
            const error = new TypeError(`The "fn" argument must be of type function. Received ${typeof fn}`);
            error.code = "ERR_INVALID_ARG_TYPE";
            throw error;
        }
        current.hooks[type].push({ fn, timeout: options?.timeout ?? Infinity });
    }

    function withCurrent(node, body) {
        const previous = current;
        current = node;
        try {
            return body();
        } finally {
            current = previous;
        }
    }

    function buildSuite(node) {
        if (typeof node.fn !== "function") {
            return;
        }
        try {
            const built = withCurrent(node, () => Reflect.apply(node.fn, undefined,
                [{ name: node.name, fullName: fullName(node), filePath: "main", signal: new AbortController().signal }]));
            if (built !== null && typeof built?.then === "function") {
                node.build = Promise.resolve(built).catch((error) => {
                    node.buildError = error;
                });
            }
        } catch (error) {
            node.buildError = error;
        }
    }

    async function settleBuilds(node) {
        if (node.build !== undefined) {
            await node.build;
        }
        for (let index = 0; index < node.children.length; index += 1) {
            if (node.children[index].kind === "suite") {
                await settleBuilds(node.children[index]);
            }
        }
    }

    function hasOnly(node) {
        return Boolean(node.options.only) || node.children.some(hasOnly);
    }

    function selfOrAncestorMatches(node) {
        for (let target = node; target !== null && target !== root; target = target.parent) {
            if (patterns.some((pattern) => pattern.test(fullName(target)))) {
                return true;
            }
        }
        return false;
    }

    function descendantMatches(node) {
        return node.children.some((child) => patterns.some((pattern) => pattern.test(fullName(child)))
            || descendantMatches(child));
    }

    function selected(node) {
        return patterns.length === 0 || selfOrAncestorMatches(node) || descendantMatches(node);
    }

    function describeError(error) {
        const max = natives.maxMessageChars();
        const cut = (text) => (max > 0 && text.length > max ? text.slice(0, max) : text);
        const show = (value) => cut(inspect(value, { compact: false, sorted: true, depth: 1000,
            maxArrayLength: Infinity, customInspect: false, getters: true }));
        if (error === null || (typeof error !== "object" && typeof error !== "function")) {
            return { name: "Error", message: cut(typeof error === "string" ? error : inspect(error)) };
        }
        const described = { name: cut(String(error.name ?? "Error")), message: cut(String(error.message ?? "")) };
        if (error.code !== undefined) {
            described.code = cut(String(error.code));
        }
        if (typeof error.operator === "string") {
            described.operator = error.operator;
        }
        if (Object.prototype.hasOwnProperty.call(error, "actual")
            && Object.prototype.hasOwnProperty.call(error, "expected") && error.operator !== "fail") {
            described.actual = show(error.actual);
            described.expected = show(error.expected);
        }
        if (typeof error.stack === "string" && !runnerErrors.has(error)) {
            described.stack = cut(userFrames(error.stack));
        }
        return described;
    }

    function userFrames(stack) {
        return stack.split("\n").filter((line) => !/\(node:test\b|^\s+at node:test\b|\(native\)$/.test(line))
            .join("\n");
    }

    function failure(message, code = "ERR_TEST_FAILURE") {
        const error = new Error(message);
        error.code = code;
        runnerErrors.add(error);
        return error;
    }

    function openEntry(node) {
        const line = natives.consoleLines();
        const entry = { name: node.name, path: node.path, status: "passed", line: node.line, durationMs: 0,
            logs: [line, line] };
        entries.push(entry);
        return entry;
    }

    function closeEntry(entry, started) {
        entry.durationMs = Math.max(0, Math.round((natives.now() - started) * 1000) / 1000);
        entry.logs[1] = natives.consoleLines();
    }

    function reportWithoutRunning(node, status, reason, error) {
        node.status = status;
        if (node.kind === "test") {
            const entry = openEntry(node);
            entry.status = status;
            if (reason !== undefined) {
                entry.reason = reason;
            }
            if (error !== undefined) {
                entry.error = describeError(error);
            }
        }
        for (let index = 0; index < node.children.length; index += 1) {
            if (selected(node.children[index])) {
                reportWithoutRunning(node.children[index], status, reason, error);
            }
        }
        node.resolveFinished();
    }

    function suiteFailure(node, error, started) {
        const entry = openEntry(node);
        entry.status = "failed";
        entry.error = describeError(error);
        closeEntry(entry, started);
    }

    function withTimeout(promise, timeout, controller) {
        if (!Number.isFinite(timeout)) {
            return promise;
        }
        let timer;
        const expired = new Promise((resolve, reject) => {
            timer = setTimeout(() => {
                const error = failure(`test timed out after ${timeout}ms`);
                error.failureType = "testTimeoutFailure";
                controller?.abort(error);
                reject(error);
            }, timeout);
        });
        return Promise.race([promise, expired]).finally(() => clearTimeout(timer));
    }

    function invoke(fn, receiver, context) {
        if (fn.length >= 2) {
            return new Promise((resolve, reject) => {
                const done = (error) => (error ? reject(error) : resolve());
                const returned = Reflect.apply(fn, receiver, [context, done]);
                if (returned !== null && typeof returned?.then === "function") {
                    reject(failure("passed a callback but also returned a Promise", "ERR_INVALID_ARG_VALUE"));
                }
            });
        }
        return Promise.resolve(Reflect.apply(fn, receiver, [context]));
    }

    async function runHooks(hooks, context) {
        for (const hook of hooks) {
            await withTimeout(invoke(hook.fn, context, context), hook.timeout);
        }
    }

    function eachHooks(node, type) {
        const chain = [];
        for (let target = node.parent; target !== null; target = target.parent) {
            chain.push(...target.hooks[type].slice().reverse());
        }
        return type === "beforeEach" ? chain.reverse() : chain;
    }

    function scheduleSubtest(parent, node) {
        parent.children.push(node);
        if (parent.chain === undefined) {
            parent.chain = runHooks(parent.hooks.before, parent.context).catch((error) => {
                parent.hookError = error;
            });
        }
        parent.chain = parent.chain.then(() => (parent.hookError === undefined ? runTest(node)
            : reportWithoutRunning(node, "cancelled", undefined, failure(CANCELLED))));
        return node.finished;
    }

    class TestContext {
        #node;
        #entry;
        #controller = new AbortController();
        #mock = new MockTracker();

        constructor(node, entry) {
            this.#node = node;
            this.#entry = entry;
        }

        get name() {
            return this.#node.name;
        }

        get fullName() {
            return fullName(this.#node);
        }

        get filePath() {
            return "main";
        }

        get signal() {
            return this.#controller.signal;
        }

        get controller() {
            return this.#controller;
        }

        get mock() {
            return this.#mock;
        }

        get assert() {
            return assert;
        }

        diagnostic(message) {
            (this.#entry.diagnostics ??= []).push(String(message));
        }

        skip(message) {
            this.#node.skipReason = message === undefined ? "" : String(message);
        }

        todo(message) {
            this.#node.todoReason = message === undefined ? "" : String(message);
        }

        // noinspection JSCheckFunctionSignatures
        test(...input) {
            const { name, options, fn } = parseTestArguments(input);
            return scheduleSubtest(this.#node, createNode("test", name, this.#node, options, fn,
                callSiteLine()));
        }

        before(fn, options) {
            withCurrent(this.#node, () => addHook("before", fn, options));
        }

        after(fn, options) {
            withCurrent(this.#node, () => addHook("after", fn, options));
        }

        beforeEach(fn, options) {
            withCurrent(this.#node, () => addHook("beforeEach", fn, options));
        }

        afterEach(fn, options) {
            withCurrent(this.#node, () => addHook("afterEach", fn, options));
        }
    }

    function finalStatus(node, entry, error) {
        if (node.options.todo || node.todoReason !== undefined) {
            entry.status = "todo";
            entry.reason = node.todoReason ?? reasonOf(node.options.todo);
            if (error !== undefined) {
                entry.error = describeError(error);
            }
            return;
        }
        if (error !== undefined) {
            entry.status = "failed";
            entry.error = describeError(error);
            return;
        }
        if (node.skipReason !== undefined) {
            entry.status = "skipped";
            entry.reason = node.skipReason;
        }
    }

    function reasonOf(option) {
        return typeof option === "string" ? option : "";
    }

    function subtestFailure(node) {
        const failed = node.children.filter((child) => child.status === "failed" || child.status === "cancelled");
        if (failed.length === 0) {
            return undefined;
        }
        const error = failure(`${failed.length} subtest${failed.length === 1 ? "" : "s"} failed`);
        error.failureType = "subtestsFailed";
        return error;
    }

    async function runTest(node) {
        if (node.options.skip) {
            reportWithoutRunning(node, "skipped", reasonOf(node.options.skip));
            return;
        }
        const entry = openEntry(node);
        const started = natives.now();
        const context = new TestContext(node, entry);
        node.context = context;
        let error;
        try {
            await runHooks(eachHooks(node, "beforeEach"), context);
            if (typeof node.fn === "function") {
                await withTimeout(withCurrent(node, () => invoke(node.fn, context, context)),
                    node.options.timeout ?? Infinity, context.controller);
            }
            if (node.chain !== undefined) {
                await node.chain;
            }
            if (node.hookError !== undefined) {
                error = node.hookError;
            }
            await runHooks(node.hooks.after, context);
        } catch (thrown) {
            error = thrown;
        }
        try {
            await runHooks(eachHooks(node, "afterEach"), context);
        } catch (thrown) {
            error ??= thrown;
        }
        context.mock.restoreAll();
        context.controller.abort();
        error ??= subtestFailure(node);
        finalStatus(node, entry, error);
        node.status = entry.status;
        closeEntry(entry, started);
        node.resolveFinished();
    }

    async function runSuite(suite) {
        const started = natives.now();
        if (suite.buildError !== undefined) {
            suiteFailure(suite, suite.buildError, started);
            suite.resolveFinished();
            return;
        }
        if (suite.options.skip || suite.options.todo) {
            reportWithoutRunning(suite, suite.options.skip ? "skipped" : "todo",
                reasonOf(suite.options.skip || suite.options.todo));
            return;
        }
        const context = { name: suite.name, fullName: fullName(suite), filePath: "main",
            signal: new AbortController().signal };
        try {
            await runHooks(suite.hooks.before, context);
        } catch (error) {
            suiteFailure(suite, error, started);
            for (const child of suite.children.filter(selected)) {
                reportWithoutRunning(child, "cancelled", undefined, failure(CANCELLED));
            }
            await runAfterHooks(suite, context, started);
            suite.resolveFinished();
            return;
        }
        for (let index = 0; index < suite.children.length; index += 1) {
            const child = suite.children[index];
            if (!selected(child)) {
                continue;
            }
            if (suite.children.some(hasOnly) && !hasOnly(child)) {
                reportWithoutRunning(child, "skipped", NOT_ONLY);
            } else if (child.kind === "suite") {
                await runSuite(child);
            } else {
                await runTest(child);
            }
        }
        await runAfterHooks(suite, context, started);
        suite.resolveFinished();
    }

    async function runAfterHooks(suite, context, started) {
        try {
            await runHooks(suite.hooks.after, context);
        } catch (error) {
            suiteFailure(suite, error, started);
        }
    }

    async function runAll() {
        const started = natives.now();
        await settleBuilds(root);
        await runSuite(root);
        const summary = { passed: 0, failed: 0, skipped: 0, todo: 0, cancelled: 0, durationMs: 0 };
        for (const entry of entries) {
            summary[entry.status] += 1;
        }
        summary.durationMs = Math.max(0, Math.round((natives.now() - started) * 1000) / 1000);
        return { tests: entries, summary, logLinesEmitted: natives.consoleLines() };
    }

    function parseTestArguments(input) {
        let [name, options, fn] = input;
        if (typeof name === "function") {
            fn = name;
            options = undefined;
            name = undefined;
        } else if (name !== null && typeof name === "object") {
            fn = options;
            options = name;
            name = undefined;
        } else if (typeof options === "function") {
            fn = options;
            options = undefined;
        }
        return { name: typeof name === "string" ? name : fn?.name || "<anonymous>", options: { ...(options ?? {}) }, fn };
    }

    function callSiteLine() {
        const frames = String(new Error().stack).split("\n").slice(1);
        let fallback;
        for (const frame of frames) {
            const match = /([^\s()]+):(\d+):(\d+)\)?$/.exec(frame.trim());
            if (match === null || match[1].startsWith("node:")) {
                continue;
            }
            if (match[1] === "main") {
                return Number(match[2]);
            }
            fallback ??= Number(match[2]);
        }
        return fallback ?? 1;
    }

    return { add, addHook, runAll, parseTestArguments, callSiteLine };
}
