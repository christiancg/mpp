function createInspect(natives) {
    const customInspect = Symbol.for("nodejs.util.inspect.custom");
    const IDENTIFIER = /^[a-zA-Z_][a-zA-Z_0-9]*$/;
    const { reduceToSingleString } = createInspectLayout();
    const defaultOptions = {
        showHidden: false, depth: 2, colors: false, customInspect: true, showProxy: false, maxArrayLength: 100,
        maxStringLength: 10000, breakLength: 80, compact: 3, sorted: false, getters: false, numericSeparator: false,
    };

    function quote(text) {
        let mark = "'";
        if (text.includes("'")) {
            mark = !text.includes('"') ? '"' : !text.includes("`") && !text.includes("${") ? "`" : "'";
        }
        let out = "";
        for (const char of text) {
            switch (char) {
                case mark:
                case "\\":
                    out += `\\${char}`;
                    break;
                case "\n":
                    out += "\\n";
                    break;
                case "\t":
                    out += "\\t";
                    break;
                case "\r":
                    out += "\\r";
                    break;
                case "\b":
                    out += "\\b";
                    break;
                case "\f":
                    out += "\\f";
                    break;
                case "\v":
                    out += "\\v";
                    break;
                default: {
                    const code = char.codePointAt(0);
                    out += code < 0x20 || code === 0x7f ? `\\x${code.toString(16).padStart(2, "0").toUpperCase()}` : char;
                }
            }
        }
        return mark + out + mark;
    }

    function formatNumber(value, separators) {
        if (Object.is(value, -0)) {
            return "-0";
        }
        const text = String(value);
        if (!separators || !Number.isInteger(value) || Math.abs(value) < 1000) {
            return text;
        }
        return text.replace(/\B(?=(\d{3})+(?!\d))/g, "_");
    }

    function formatPrimitive(ctx, value) {
        switch (typeof value) {
            case "string": {
                const trimmed = value.length > ctx.maxStringLength ? value.slice(0, ctx.maxStringLength) : value;
                const remaining = value.length - trimmed.length;
                return quote(trimmed) + (remaining > 0 ? `... ${remaining} more character${remaining > 1 ? "s" : ""}` : "");
            }
            case "number":
                return formatNumber(value, ctx.numericSeparator);
            case "bigint":
                return `${value}n`;
            case "symbol":
                return value.toString();
            default:
                return String(value);
        }
    }

    function constructorName(value) {
        let target = value;
        while (target !== null && target !== undefined) {
            const descriptor = Object.getOwnPropertyDescriptor(target, "constructor");
            if (descriptor !== undefined && typeof descriptor.value === "function" && descriptor.value.name !== "") {
                return descriptor.value.name;
            }
            target = Object.getPrototypeOf(target);
        }
        return null;
    }

    function prefix(name, tag, fallback, size = "") {
        if (name === null) {
            return tag !== "" && fallback !== tag ? `[${fallback}${size}: null prototype] [${tag}] `
                : `[${fallback}${size}: null prototype] `;
        }
        return tag !== "" && name !== tag ? `${name}${size} [${tag}] ` : `${name}${size} `;
    }

    function formatKey(key) {
        if (typeof key === "symbol") {
            return key.toString();
        }
        return IDENTIFIER.test(key) ? key : quote(key);
    }

    function formatProperty(ctx, value, level, key, inArray) {
        const descriptor = Object.getOwnPropertyDescriptor(value, key) ?? { value: value[key], enumerable: true };
        let text;
        if (descriptor.get !== undefined || descriptor.set !== undefined) {
            const kind = descriptor.get && descriptor.set ? "Getter/Setter" : descriptor.get ? "Getter" : "Setter";
            if (ctx.getters && descriptor.get !== undefined) {
                try {
                    text = `[${kind}: ${formatValue(ctx, descriptor.get.call(value), level + 1)}]`;
                } catch (error) {
                    text = `[${kind}: <Inspection threw (${error.message})>]`;
                }
            } else {
                text = `[${kind}]`;
            }
        } else {
            ctx.indentationLvl += 2;
            text = formatValue(ctx, descriptor.value, level + 1);
            ctx.indentationLvl -= 2;
        }
        if (inArray) {
            return text;
        }
        const name = descriptor.enumerable === false ? `[${formatKey(key)}]` : formatKey(key);
        return `${name}: ${text}`;
    }

    function ownKeys(ctx, value) {
        const names = ctx.showHidden ? Object.getOwnPropertyNames(value) : Object.keys(value);
        const symbols = Object.getOwnPropertySymbols(value)
            .filter((symbol) => ctx.showHidden || Object.getOwnPropertyDescriptor(value, symbol).enumerable);
        const keys = [...names, ...symbols];
        return ctx.sorted ? keys.sort() : keys;
    }

    function functionBase(value, name) {
        const source = Function.prototype.toString.call(value);
        if (source.startsWith("class") && /^class\b/.test(source)) {
            const parent = Object.getPrototypeOf(value);
            const extended = parent && parent !== Function.prototype && parent.name ? ` extends ${parent.name}` : "";
            return `[class ${value.name || "(anonymous)"}${extended}]`;
        }
        const tag = Object.prototype.toString.call(value).slice(8, -1);
        const kind = ["AsyncFunction", "GeneratorFunction", "AsyncGeneratorFunction"].includes(tag) ? tag : "Function";
        const label = value.name ? `${kind}: ${value.name}` : `${kind} (anonymous)`;
        return name === null ? `[${label}] [null prototype]` : `[${label}]`;
    }

    function hexBytes(bytes, limit) {
        const shown = Array.from(bytes.subarray(0, limit), (byte) => (byte + 0x100).toString(16).slice(1)).join(" ");
        return bytes.length > limit ? `${shown} ... ${bytes.length - limit} more byte${bytes.length - limit > 1 ? "s" : ""}`
            : shown;
    }

    function formatValue(ctx, value, level) {
        if (value === null || (typeof value !== "object" && typeof value !== "function")) {
            return formatPrimitive(ctx, value);
        }
        const target = natives.proxyTarget(value);
        if (target !== undefined) {
            if (ctx.showProxy) {
                return `Proxy [ ${formatValue(ctx, target, level + 1)}, ${formatValue(ctx, natives.proxyHandler(value),
                    level + 1)} ]`;
            }
            return `Proxy(${formatValue(ctx, target, level)})`;
        }
        if (ctx.customInspect) {
            const custom = value[customInspect];
            if (typeof custom === "function" && custom !== inspect) {
                const depth = ctx.depth === null ? null : ctx.depth - level;
                const options = { ...ctx, depth, stylize: (text) => String(text) };
                const result = custom.call(value, depth, options, inspect);
                return typeof result === "string" ? result : formatValue(ctx, result, level);
            }
        }
        if (ctx.seen.includes(value)) {
            if (!ctx.circular.has(value)) {
                ctx.circular.set(value, ctx.circular.size + 1);
            }
            return `[Circular *${ctx.circular.get(value)}]`;
        }
        return formatRaw(ctx, value, level);
    }

    function describeShallow(value, name, kind) {
        if (Array.isArray(value)) {
            return "[Array]";
        }
        return `[${name === null ? `${kind}: null prototype` : name || kind}]`;
    }

    function kindFamily(kind) {
        const separator = kind.indexOf(":");
        return separator < 0 ? kind : kind.slice(0, separator);
    }

    function kindLabel(kind) {
        return kind.slice(kind.indexOf(":") + 1);
    }

    function objectBraces(name, tag) {
        const label = name === "Object" ? (tag !== "" ? `Object [${tag}] ` : "") : prefix(name, tag, "Object");
        return [`${label}{`, "}"];
    }

    function formatRaw(ctx, value, level) {
        const name = constructorName(value);
        const toStringTag = value[Symbol.toStringTag];
        const tag = typeof toStringTag === "string" ? toStringTag : "";
        const kind = natives.kindOf(value);
        let keys = ownKeys(ctx, value);
        let base = "";
        let braces;
        let output = [];
        let isArrayLike = false;
        const extras = [];
        if (ctx.depth !== null && level > ctx.depth && kind !== "function") {
            return describeShallow(value, name, tag || "Object");
        }
        ctx.seen.push(value);
        ctx.currentDepth = level;
        switch (kindFamily(kind)) {
            case "array":
                isArrayLike = true;
                braces = [`${name === "Array" ? "" : prefix(name, tag, "Array", `(${value.length})`)}[`, "]"];
                keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key || key === "4294967295");
                output = formatArray(ctx, value, level);
                break;
            case "typedarray": {
                isArrayLike = true;
                if (name === "Buffer") {
                    ctx.seen.pop();
                    return `<Buffer${value.length === 0 ? "" : ` ${hexBytes(value, 50)}`}>`;
                }
                braces = [`${prefix(name, tag, "TypedArray", `(${value.length})`)}[`, "]"];
                keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key);
                const shown = Math.min(value.length, ctx.maxArrayLength);
                for (let index = 0; index < shown; index += 1) {
                    output.push(formatPrimitive(ctx, value[index]));
                }
                if (value.length > shown) {
                    output.push(`... ${value.length - shown} more item${value.length - shown > 1 ? "s" : ""}`);
                }
                break;
            }
            case "map":
                braces = [`${prefix(name, tag, "Map", `(${value.size})`)}{`, "}"];
                ctx.indentationLvl += 2;
                for (const [key, entry] of value) {
                    output.push(`${formatValue(ctx, key, level + 1)} => ${formatValue(ctx, entry, level + 1)}`);
                }
                ctx.indentationLvl -= 2;
                break;
            case "set":
                braces = [`${prefix(name, tag, "Set", `(${value.size})`)}{`, "}"];
                ctx.indentationLvl += 2;
                for (const entry of value) {
                    output.push(formatValue(ctx, entry, level + 1));
                }
                ctx.indentationLvl -= 2;
                break;
            case "weakmap":
            case "weakset":
                braces = [`${prefix(name, tag, kind === "weakmap" ? "WeakMap" : "WeakSet")}{`, "}"];
                output.push("<items unknown>");
                break;
            case "function":
                base = functionBase(value, name);
                keys = keys.filter((key) => key !== "prototype");
                if (keys.length === 0) {
                    ctx.seen.pop();
                    return base;
                }
                braces = ["{", "}"];
                break;
            case "regexp":
                base = RegExp.prototype.toString.call(value);
                if (keys.length === 0) {
                    ctx.seen.pop();
                    return base;
                }
                braces = ["{", "}"];
                break;
            case "date":
                base = Number.isNaN(value.getTime()) ? "Invalid Date" : value.toISOString();
                if (keys.length === 0) {
                    ctx.seen.pop();
                    return base;
                }
                braces = ["{", "}"];
                break;
            case "error": {
                const stack = typeof value.stack === "string" && value.stack.length > 0 ? value.stack
                    : `${value.name}: ${value.message}`;
                base = stack.includes(value.message ?? "") ? stack : `${value.name}: ${value.message}\n${stack}`;
                if (!base.includes("\n    at")) {
                    base = `[${base}]`;
                }
                keys = keys.filter((key) => key !== "stack" && key !== "message");
                if ("cause" in value && !keys.includes("cause")) {
                    extras.push(`[cause]: ${formatValue(ctx, value.cause, level + 1)}`);
                }
                if (keys.length === 0 && extras.length === 0) {
                    ctx.seen.pop();
                    return base;
                }
                braces = ["{", "}"];
                break;
            }
            case "promise": {
                braces = [`${prefix(name, tag, "Promise")}{`, "}"];
                const [state, result] = natives.promiseState(value);
                if (state === "pending") {
                    output.push("<pending>");
                } else {
                    ctx.indentationLvl += 2;
                    const text = formatValue(ctx, result, level + 1);
                    ctx.indentationLvl -= 2;
                    output.push(state === "rejected" ? `<rejected> ${text}` : text);
                }
                break;
            }
            case "arraybuffer":
                braces = [`${prefix(name, tag, "ArrayBuffer")}{`, "}"];
                output.push(`[Uint8Contents]: <${hexBytes(new Uint8Array(value), ctx.maxArrayLength)}>`,
                    `[byteLength]: ${formatNumber(value.byteLength)}`);
                break;
            case "dataview":
                braces = [`${prefix(name, tag, "DataView")}{`, "}"];
                output.push(`[byteLength]: ${value.byteLength}`, `[byteOffset]: ${value.byteOffset}`,
                    `[buffer]: ${formatValue(ctx, value.buffer, level + 1)}`);
                break;
            case "value":
                if (keys.length === 0) {
                    ctx.seen.pop();
                    return `[${kindLabel(kind)}: ${String(value)}]`;
                }
                braces = objectBraces(name, tag);
                break;
            case "boxed": {
                const label = kindLabel(kind);
                base = `[${label}: ${formatPrimitive({ ...ctx, maxStringLength: Infinity }, natives.primitiveOf(value))}]`;
                if (label === "String") {
                    keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key);
                }
                if (keys.length === 0) {
                    ctx.seen.pop();
                    return base;
                }
                braces = ["{", "}"];
                break;
            }
            case "arguments":
                isArrayLike = true;
                braces = ["[Arguments] [", "]"];
                output = formatArray(ctx, value, level);
                keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key);
                break;
            case "module":
                braces = ["[Module: null prototype] {", "}"];
                break;
            default:
                braces = objectBraces(name, tag);
        }
        for (const key of keys) {
            output.push(formatProperty(ctx, value, level, key, false));
        }
        output.push(...extras);
        ctx.seen.pop();
        let result;
        if (output.length === 0 && base === "") {
            result = `${braces[0]}${braces[1]}`;
        } else {
            result = reduceToSingleString(ctx, output, base, braces, isArrayLike, level, value);
        }
        const reference = ctx.circular.get(value);
        return reference === undefined ? result : `<ref *${reference}> ${result}`;
    }

    function formatArray(ctx, value, level) {
        const output = [];
        const length = value.length;
        const shown = Math.min(length, ctx.maxArrayLength);
        let holes = 0;
        const flushHoles = () => {
            if (holes > 0) {
                output.push(`<${holes} empty item${holes > 1 ? "s" : ""}>`);
                holes = 0;
            }
        };
        for (let index = 0; index < shown; index += 1) {
            if (!Object.prototype.hasOwnProperty.call(value, index)) {
                holes += 1;
                continue;
            }
            flushHoles();
            output.push(formatProperty(ctx, value, level, String(index), true));
        }
        flushHoles();
        if (length > shown) {
            output.push(`... ${length - shown} more item${length - shown > 1 ? "s" : ""}`);
        }
        return output;
    }

    function inspect(value, options, ...legacy) {
        const ctx = { ...defaultOptions, ...inspect.defaultOptions, seen: [], circular: new Map(), indentationLvl: 0,
            currentDepth: 0 };
        if (typeof options === "boolean") {
            ctx.showHidden = options;
            if (legacy.length > 0) {
                ctx.depth = legacy[0];
            }
        } else if (options !== null && typeof options === "object") {
            Object.assign(ctx, options);
        }
        if (ctx.depth === Infinity) {
            ctx.depth = null;
        }
        if (ctx.compact === true || ctx.compact === false) {
            ctx.compact = ctx.compact ? 3 : 0;
        }
        return formatValue(ctx, value, 0);
    }
    inspect.custom = customInspect;
    inspect.defaultOptions = { ...defaultOptions };

    return { inspect, formatNumber };
}
