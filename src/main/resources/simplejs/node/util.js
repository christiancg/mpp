export default (natives) => {
    const customPromisify = Symbol.for("nodejs.util.promisify.custom");
    const { inspect, formatNumber } = createInspect(natives);

    function invalidArgType(name, expected, value) {
        const error = new TypeError(`The "${name}" argument must be ${expected}. Received ${value === null ? "null"
            : typeof value === "function" ? "function" : typeof value === "object" ? "an instance of Object"
                : `type ${typeof value}`}`);
        error.code = "ERR_INVALID_ARG_TYPE";
        return error;
    }

    function formatWithOptions(options, ...args) {
        if (options === null || typeof options !== "object") {
            throw invalidArgType("inspectOptions", "of type object", options);
        }
        return formatValues(options, args);
    }

    function formatValues(options, values) {
        if (values.length === 0) {
            return "";
        }
        const [first, ...args] = values;
        if (typeof first !== "string") {
            return [first, ...args].map((item) => typeof item === "string" ? item : inspect(item, options)).join(" ");
        }
        let index = 0;
        let out = "";
        let last = 0;
        for (let position = 0; position < first.length - 1; position += 1) {
            if (first[position] !== "%") {
                continue;
            }
            const marker = first[position + 1];
            if (marker === "%") {
                out += first.slice(last, position) + "%";
                last = position + 2;
                position += 1;
                continue;
            }
            if (index >= args.length || !"sdifjoOc".includes(marker)) {
                continue;
            }
            const arg = args[index];
            let text;
            switch (marker) {
                case "s":
                    text = typeof arg === "bigint" ? `${arg}n`
                        : typeof arg === "object" && arg !== null && !hasOwnToString(arg)
                            ? inspect(arg, { ...options, depth: 0, colors: false, compact: 3 })
                            : Object.is(arg, -0) ? "-0" : String(arg);
                    break;
                case "d":
                    text = typeof arg === "bigint" ? `${arg}n` : typeof arg === "symbol" ? "NaN"
                        : formatNumber(Number(arg));
                    break;
                case "i":
                    text = typeof arg === "bigint" ? `${arg}n` : typeof arg === "symbol" ? "NaN"
                        : formatNumber(parseInt(arg));
                    break;
                case "f":
                    text = typeof arg === "symbol" ? "NaN" : formatNumber(parseFloat(arg));
                    break;
                case "j":
                    try {
                        text = JSON.stringify(arg);
                    } catch {
                        text = "[Circular]";
                    }
                    break;
                case "o":
                    text = inspect(arg, { ...options, showHidden: true, showProxy: true, depth: 4 });
                    break;
                case "O":
                    text = inspect(arg, options);
                    break;
                default:
                    text = "";
            }
            out += first.slice(last, position) + text;
            last = position + 2;
            position += 1;
            index += 1;
        }
        out += first.slice(last);
        for (; index < args.length; index += 1) {
            const arg = args[index];
            out += ` ${typeof arg === "string" ? arg : inspect(arg, options)}`;
        }
        return out;
    }

    function hasOwnToString(value) {
        let target = value;
        while (target !== null && target !== Object.prototype && target !== Error.prototype) {
            if (Object.prototype.hasOwnProperty.call(target, "toString")) {
                return true;
            }
            target = Object.getPrototypeOf(target);
        }
        return false;
    }

    function format(...args) {
        return formatValues({}, args);
    }

    function promisify(original) {
        if (typeof original !== "function") {
            const error = new TypeError('The "original" argument must be of type function');
            error.code = "ERR_INVALID_ARG_TYPE";
            throw error;
        }
        if (typeof original[customPromisify] === "function") {
            return original[customPromisify];
        }
        function promisified(...args) {
            return new Promise((resolve, reject) => {
                Reflect.apply(original, this, [...args, (error, value) => error ? reject(error) : resolve(value)]);
            });
        }
        Object.setPrototypeOf(promisified, Object.getPrototypeOf(original));
        Object.defineProperty(promisified, customPromisify, { value: promisified, configurable: true });
        return Object.defineProperties(promisified, Object.getOwnPropertyDescriptors(original));
    }
    promisify.custom = customPromisify;

    function callbackify(original) {
        if (typeof original !== "function") {
            const error = new TypeError('The "original" argument must be of type function');
            error.code = "ERR_INVALID_ARG_TYPE";
            throw error;
        }
        return function callbackified(...args) {
            const callback = args.pop();
            if (typeof callback !== "function") {
                const error = new TypeError('The last argument must be of type function');
                error.code = "ERR_INVALID_ARG_TYPE";
                throw error;
            }
            Reflect.apply(original, this, args).then(
                (value) => queueMicrotask(() => callback(null, value)),
                (reason) => {
                    let error = reason;
                    if (!reason) {
                        error = new Error("Promise was rejected with a falsy value");
                        error.code = "ERR_FALSY_VALUE_REJECTION";
                        error.reason = reason;
                    }
                    queueMicrotask(() => callback(error));
                });
        };
    }

    const warned = new Set();
    function deprecate(fn, message, code) {
        if (fn === null || (typeof fn !== "function" && typeof fn !== "object")) {
            throw invalidArgType("fn", "of type function", fn);
        }
        return function deprecated(...args) {
            const key = code ?? message;
            if (!warned.has(key)) {
                warned.add(key);
                console.warn(`${code ? `[${code}] ` : ""}DeprecationWarning: ${message}`);
            }
            return new.target ? Reflect.construct(fn, args, new.target) : Reflect.apply(fn, this, args);
        };
    }

    function inherits(ctor, superCtor) {
        Object.defineProperty(ctor, "super_", { value: superCtor, writable: true, configurable: true });
        Object.setPrototypeOf(ctor.prototype, superCtor.prototype);
    }

    function isDeepStrictEqual(a, b, seen = new Map()) {
        if (Object.is(a, b)) {
            return true;
        }
        if (typeof a !== "object" || typeof b !== "object" || a === null || b === null) {
            return false;
        }
        if (Object.getPrototypeOf(a) !== Object.getPrototypeOf(b)) {
            return false;
        }
        if (seen.get(a) === b) {
            return true;
        }
        seen.set(a, b);
        const kind = natives.kindOf(a);
        if (kind !== natives.kindOf(b)) {
            return false;
        }
        if (kind === "date" && a.getTime() !== b.getTime()) {
            return false;
        }
        if (kind === "regexp" && String(a) !== String(b)) {
            return false;
        }
        if (kind.startsWith("boxed:") && !Object.is(natives.primitiveOf(a), natives.primitiveOf(b))) {
            return false;
        }
        if (kind === "error" && (a.message !== b.message || a.name !== b.name)) {
            return false;
        }
        if (kind === "typedarray" || kind === "arraybuffer" || kind === "dataview") {
            const left = new Uint8Array(kind === "typedarray" ? a.buffer : a, kind === "arraybuffer" ? 0 : a.byteOffset,
                a.byteLength);
            const right = new Uint8Array(kind === "typedarray" ? b.buffer : b, kind === "arraybuffer" ? 0 : b.byteOffset,
                b.byteLength);
            if (left.length !== right.length || left.some((byte, index) => byte !== right[index])) {
                return false;
            }
        }
        if (kind === "map") {
            if (a.size !== b.size) {
                return false;
            }
            for (const [key, value] of a) {
                if (!b.has(key) || !isDeepStrictEqual(value, b.get(key), seen)) {
                    return false;
                }
            }
        }
        if (kind === "set") {
            if (a.size !== b.size) {
                return false;
            }
            for (const value of a) {
                if (!b.has(value) && ![...b].some((other) => isDeepStrictEqual(value, other, seen))) {
                    return false;
                }
            }
        }
        if (Array.isArray(a) && a.length !== b.length) {
            return false;
        }
        const keysA = Reflect.ownKeys(a).filter((key) => Object.prototype.propertyIsEnumerable.call(a, key));
        const keysB = Reflect.ownKeys(b).filter((key) => Object.prototype.propertyIsEnumerable.call(b, key));
        if (keysA.length !== keysB.length) {
            return false;
        }
        return keysA.every((key) => Object.prototype.propertyIsEnumerable.call(b, key)
            && isDeepStrictEqual(a[key], b[key], seen));
    }

    const kind = (value) => value !== null && (typeof value === "object" || typeof value === "function")
        ? natives.kindOf(value) : "primitive";
    const typedNamed = (name) => (value) => kind(value) === "typedarray"
        && Object.prototype.toString.call(value) === `[object ${name}]`;
    const types = {
        isPromise: (value) => kind(value) === "promise",
        isRegExp: (value) => kind(value) === "regexp",
        isDate: (value) => kind(value) === "date",
        isMap: (value) => kind(value) === "map",
        isSet: (value) => kind(value) === "set",
        isWeakMap: (value) => kind(value) === "weakmap",
        isWeakSet: (value) => kind(value) === "weakset",
        isNativeError: (value) => kind(value) === "error",
        isTypedArray: (value) => kind(value) === "typedarray",
        isArrayBuffer: (value) => kind(value) === "arraybuffer",
        isAnyArrayBuffer: (value) => kind(value) === "arraybuffer",
        isSharedArrayBuffer: () => false,
        isArrayBufferView: (value) => kind(value) === "typedarray" || kind(value) === "dataview",
        isDataView: (value) => kind(value) === "dataview",
        isAsyncFunction: (value) => typeof value === "function"
            && ["AsyncFunction", "AsyncGeneratorFunction"].includes(Object.prototype.toString.call(value).slice(8, -1)),
        isGeneratorFunction: (value) => typeof value === "function"
            && ["GeneratorFunction", "AsyncGeneratorFunction"].includes(Object.prototype.toString.call(value).slice(8, -1)),
        isGeneratorObject: (value) => kind(value) === "generator",
        isBoxedPrimitive: (value) => kind(value).startsWith("boxed:"),
        isNumberObject: (value) => kind(value) === "boxed:Number",
        isStringObject: (value) => kind(value) === "boxed:String",
        isBooleanObject: (value) => kind(value) === "boxed:Boolean",
        isBigIntObject: (value) => kind(value) === "boxed:BigInt",
        isSymbolObject: (value) => kind(value) === "boxed:Symbol",
        isProxy: (value) => value !== null && (typeof value === "object" || typeof value === "function")
            && natives.proxyTarget(value) !== undefined,
        isModuleNamespaceObject: (value) => kind(value) === "module",
        isArgumentsObject: (value) => kind(value) === "arguments",
        isExternal: () => false,
        isCryptoKey: (value) => value !== null && typeof value === "object"
            && Object.prototype.toString.call(value) === "[object CryptoKey]",
        isKeyObject: (value) => value !== null && typeof value === "object" && value.constructor?.name === "KeyObject",
    };
    for (const name of ["Uint8Array", "Uint8ClampedArray", "Uint16Array", "Uint32Array", "Int8Array", "Int16Array",
        "Int32Array", "Float32Array", "Float64Array", "BigInt64Array", "BigUint64Array"]) {
        types[`is${name}`] = typedNamed(name);
    }

    const debuglog = () => {
        const log = () => undefined;
        log.enabled = false;
        return log;
    };

    return {
        format,
        formatWithOptions,
        inspect,
        promisify,
        callbackify,
        deprecate,
        inherits,
        isDeepStrictEqual,
        types,
        debuglog,
        debug: debuglog,
        isArray: Array.isArray,
        isError: (value) => kind(value) === "error",
        isFunction: (value) => typeof value === "function",
        isString: (value) => typeof value === "string",
        isNumber: (value) => typeof value === "number",
        isBoolean: (value) => typeof value === "boolean",
        isUndefined: (value) => value === undefined,
        isNull: (value) => value === null,
        isNullOrUndefined: (value) => value === null || value === undefined,
        isObject: (value) => value !== null && typeof value === "object",
        isPrimitive: (value) => value === null || (typeof value !== "object" && typeof value !== "function"),
        isSymbol: (value) => typeof value === "symbol",
        isRegExp: types.isRegExp,
        isDate: types.isDate,
        stripVTControlCharacters: (text) => {
            if (typeof text !== "string") {
                throw invalidArgType("str", "of type string", text);
            }
            return text.replace(/\u001b\[[0-9;]*[A-Za-z]|\u009b[0-9;]*[A-Za-z]/g, "");
        },
        styleText: (formatName, text) => {
            if (typeof text !== "string") {
                throw invalidArgType("text", "of type string", text);
            }
            if (typeof formatName !== "string" && !Array.isArray(formatName)) {
                throw invalidArgType("format", "of type string or an instance of Array", formatName);
            }
            return text;
        },
        toUSVString: (text) => `${text}`.toWellFormed(),
        TextEncoder,
        TextDecoder,
    };
};
