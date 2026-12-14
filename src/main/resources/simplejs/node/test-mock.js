function createMockTools(natives) {
    const doubleStacks = { fetch: [], net: [] };

    function invalidArgType(name, expected, value) {
        const error = new TypeError(`The "${name}" argument must be ${expected}. Received ${value === null ? "null"
            : typeof value === "object" ? "an instance of Object" : `type ${typeof value}`}`);
        error.code = "ERR_INVALID_ARG_TYPE";
        return error;
    }

    function requireTests() {
        if (!natives.runsTests()) {
            throw new Error("tests run only from RUN_SCRIPT");
        }
    }

    function applyDouble(kind) {
        const stack = doubleStacks[kind];
        const handler = stack.length === 0 ? null : stack[stack.length - 1].handler;
        if (kind === "fetch") {
            natives.installFetchDouble(handler);
        } else {
            natives.installNetDouble(handler);
        }
    }

    function aborted(signal) {
        return new Promise((resolve, reject) => {
            signal.addEventListener("abort", () => reject(signal.reason), { once: true });
        });
    }

    function asResponse(answer, request) {
        if (answer === undefined) {
            throw new Error(`fetch: no double answered ${request.method} ${request.url}`);
        }
        if (answer instanceof Response) {
            return answer;
        }
        if (answer !== null && typeof answer === "object" && Object.getPrototypeOf(answer) === Object.prototype) {
            const body = answer.body === undefined || answer.body === null || typeof answer.body === "string"
                || answer.body instanceof Uint8Array || answer.body instanceof ArrayBuffer
                ? answer.body ?? null : JSON.stringify(answer.body);
            // noinspection JSCheckFunctionSignatures
            return new Response(body, { status: answer.status ?? 200, statusText: answer.statusText,
                headers: answer.headers });
        }
        throw new TypeError("fetch: a double must answer a Response, a { status, headers, body } object or undefined");
    }

    function fetchDispatcher(handler) {
        return async (input, init) => {
            const request = new Request(input, init);
            if (request.signal.aborted) {
                throw request.signal.reason;
            }
            const answer = await Promise.race([Promise.resolve().then(() => handler(request)),
                aborted(request.signal)]);
            return asResponse(answer, request);
        };
    }

    function installDouble(kind, handler) {
        requireTests();
        if (typeof handler !== "function") {
            throw invalidArgType("handler", "of type function", handler);
        }
        const entry = { handler: kind === "fetch" ? fetchDispatcher(handler) : handler };
        doubleStacks[kind].push(entry);
        applyDouble(kind);
        return {
            restore() {
                const index = doubleStacks[kind].indexOf(entry);
                if (index >= 0) {
                    doubleStacks[kind].splice(index, 1);
                    applyDouble(kind);
                }
            },
        };
    }

    const resourceStacks = new Map();

    function serviceDouble(value) {
        if (value === null || typeof value !== "object" || Array.isArray(value)
            || !Object.values(value).some((member) => typeof member === "function")) {
            return value;
        }
        const stub = {};
        for (const [key, member] of Object.entries(value)) {
            stub[key] = typeof member !== "function" ? member
                : (...args) => new Promise((resolve) => resolve(member.apply(value, args)));
        }
        return Object.freeze(stub);
    }

    function applyResource(name) {
        const stack = resourceStacks.get(name) ?? [];
        natives.installResourceDouble(name, stack.length === 0 ? undefined : stack[stack.length - 1].value,
            stack.length > 0);
    }

    function installResource(name, value) {
        requireTests();
        if (typeof name !== "string") {
            throw invalidArgType("name", "of type string", name);
        }
        const entry = { value: serviceDouble(value) };
        const stack = resourceStacks.get(name) ?? [];
        stack.push(entry);
        resourceStacks.set(name, stack);
        applyResource(name);
        return {
            restore() {
                const index = stack.indexOf(entry);
                if (index >= 0) {
                    stack.splice(index, 1);
                    applyResource(name);
                }
            },
        };
    }

    class MockFunctionContext {
        #calls = [];
        #implementation;
        #original;
        #onceImplementations = new Map();
        #times;
        #restore;

        constructor(implementation, original, times, restore) {
            this.#implementation = implementation;
            this.#original = original;
            this.#times = times;
            this.#restore = restore;
        }

        get calls() {
            return this.#calls.slice();
        }

        callCount() {
            return this.#calls.length;
        }

        mockImplementation(implementation) {
            if (typeof implementation !== "function") {
                throw invalidArgType("implementation", "of type function", implementation);
            }
            this.#implementation = implementation;
        }

        mockImplementationOnce(implementation, onCall) {
            if (typeof implementation !== "function") {
                throw invalidArgType("implementation", "of type function", implementation);
            }
            const call = onCall ?? this.#calls.length;
            if (!Number.isInteger(call) || call < 0) {
                const error = new RangeError(`The value of "onCall" is out of range. It must be an integer >= 0. Received ${call}`);
                error.code = "ERR_OUT_OF_RANGE";
                throw error;
            }
            this.#onceImplementations.set(call, implementation);
        }

        resetCalls() {
            this.#calls = [];
        }

        restore() {
            if (this.#restore !== undefined) {
                this.#restore();
                return;
            }
            this.#implementation = this.#original;
        }

        implementationFor(call) {
            const once = this.#onceImplementations.get(call);
            if (once !== undefined) {
                this.#onceImplementations.delete(call);
                return once;
            }
            if (call >= this.#times) {
                return this.#original;
            }
            return this.#implementation;
        }

        record(entry) {
            this.#calls.push(entry);
        }

        nextCall() {
            return this.#calls.length;
        }
    }

    function createMockFunction(original, implementation, times, restore) {
        const context = new MockFunctionContext(implementation, original, times, restore);
        function mocked(...args) {
            const target = new.target;
            const call = context.nextCall();
            const current = context.implementationFor(call);
            const entry = { arguments: args, error: undefined, result: undefined, stack: new Error(), target,
                this: target === undefined ? this : undefined };
            try {
                const result = target === undefined ? Reflect.apply(current, this, args)
                    : Reflect.construct(current, args, target);
                entry.result = result;
                if (target !== undefined) {
                    entry.this = result;
                }
                context.record(entry);
                return result;
            } catch (error) {
                entry.error = error;
                context.record(entry);
                throw error;
            }
        }
        Object.defineProperty(mocked, "name", { value: original.name, configurable: true });
        Object.defineProperty(mocked, "length", { value: original.length, configurable: true });
        Object.defineProperty(mocked, "mock", { value: context, enumerable: false, configurable: true });
        return mocked;
    }

    function timesOf(options) {
        const times = options?.times ?? Infinity;
        if (times !== Infinity && (!Number.isInteger(times) || times < 1)) {
            const error = new RangeError(`The value of "options.times" is out of range. It must be >= 1 && <= Infinity. Received ${times}`);
            error.code = "ERR_OUT_OF_RANGE";
            throw error;
        }
        return times;
    }

    class MockTracker {
        #mocks = [];
        #doubles = [];

        fn(original = function () {}, implementation = original, options = {}) {
            if (original !== null && typeof original === "object") {
                options = original;
                original = function () {};
                implementation = original;
            } else if (implementation !== null && typeof implementation === "object") {
                options = implementation;
                implementation = original;
            }
            if (typeof original !== "function") {
                throw invalidArgType("original", "of type function", original);
            }
            if (typeof implementation !== "function") {
                throw invalidArgType("implementation", "of type function", implementation);
            }
            const mocked = createMockFunction(original, implementation, timesOf(options));
            this.#mocks.push(mocked.mock);
            return mocked;
        }

        method(object, methodName, implementation, options = {}) {
            if (object === null || (typeof object !== "object" && typeof object !== "function")) {
                throw invalidArgType("object", "of type object", object);
            }
            if (implementation !== null && typeof implementation === "object") {
                options = implementation;
                implementation = undefined;
            }
            const accessor = options.getter ? "get" : options.setter ? "set" : null;
            const descriptor = findDescriptor(object, methodName);
            if (descriptor === undefined) {
                throw invalidArgType("methodName", "a property of the object", methodName);
            }
            const original = accessor === null ? descriptor.value : descriptor[accessor];
            if (typeof original !== "function") {
                throw invalidArgType("methodName", accessor === null ? "a method" : `a ${accessor}ter`, original);
            }
            const hadOwn = Object.prototype.hasOwnProperty.call(object, methodName);
            const ownDescriptor = hadOwn ? Object.getOwnPropertyDescriptor(object, methodName) : undefined;
            const restore = () => {
                if (hadOwn) {
                    Object.defineProperty(object, methodName, ownDescriptor);
                } else {
                    delete object[methodName];
                }
            };
            const mocked = createMockFunction(original, implementation ?? original, timesOf(options), restore);
            const replacement = accessor === null ? { ...descriptor, value: mocked }
                : { configurable: descriptor.configurable, enumerable: descriptor.enumerable, get: descriptor.get,
                    set: descriptor.set, [accessor]: mocked };
            Object.defineProperty(object, methodName, replacement);
            this.#mocks.push(mocked.mock);
            return mocked;
        }

        getter(object, methodName, implementation, options = {}) {
            return this.method(object, methodName, implementation, { ...options, getter: true });
        }

        setter(object, methodName, implementation, options = {}) {
            return this.method(object, methodName, implementation, { ...options, setter: true });
        }

        fetch(handler) {
            const installed = installDouble("fetch", handler);
            this.#doubles.push(installed);
            return installed;
        }

        net(handler) {
            const installed = installDouble("net", handler);
            this.#doubles.push(installed);
            return installed;
        }

        resource(name, value) {
            const installed = installResource(name, value);
            this.#doubles.push(installed);
            return installed;
        }

        reset() {
            this.restoreAll();
            this.#mocks = [];
            this.#doubles = [];
        }

        restoreAll() {
            for (const context of this.#mocks.slice().reverse()) {
                context.restore();
            }
            for (const installed of this.#doubles.slice().reverse()) {
                installed.restore();
            }
        }
    }

    function findDescriptor(object, name) {
        let target = object;
        while (target !== null && target !== undefined) {
            const descriptor = Object.getOwnPropertyDescriptor(target, name);
            if (descriptor !== undefined) {
                return descriptor;
            }
            target = Object.getPrototypeOf(target);
        }
        return undefined;
    }

    return { MockTracker, requireTests };
}
