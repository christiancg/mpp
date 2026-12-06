function createInspect(natives) {
    const customInspect = Symbol.for("nodejs.util.inspect.custom");
    const IDENTIFIER = /^[a-zA-Z_][a-zA-Z_0-9]*$/;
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
            const code = char.codePointAt(0);
            if (char === mark || char === "\\") {
                out += `\\${char}`;
            } else if (char === "\n") {
                out += "\\n";
            } else if (char === "\t") {
                out += "\\t";
            } else if (char === "\r") {
                out += "\\r";
            } else if (char === "\b") {
                out += "\\b";
            } else if (char === "\f") {
                out += "\\f";
            } else if (char === "\v") {
                out += "\\v";
            } else if (code < 0x20 || code === 0x7f) {
                out += `\\x${code.toString(16).padStart(2, "0").toUpperCase()}`;
            } else {
                out += char;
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
        if (Array.isArray(value)) {
            isArrayLike = true;
            braces = [`${name === "Array" ? "" : prefix(name, tag, "Array", `(${value.length})`)}[`, "]"];
            keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key || key === "4294967295");
            output = formatArray(ctx, value, level);
        } else if (kind === "typedarray") {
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
        } else if (kind === "map") {
            braces = [`${prefix(name, tag, "Map", `(${value.size})`)}{`, "}"];
            ctx.indentationLvl += 2;
            for (const [key, entry] of value) {
                output.push(`${formatValue(ctx, key, level + 1)} => ${formatValue(ctx, entry, level + 1)}`);
            }
            ctx.indentationLvl -= 2;
        } else if (kind === "set") {
            braces = [`${prefix(name, tag, "Set", `(${value.size})`)}{`, "}"];
            ctx.indentationLvl += 2;
            for (const entry of value) {
                output.push(formatValue(ctx, entry, level + 1));
            }
            ctx.indentationLvl -= 2;
        } else if (kind === "weakmap" || kind === "weakset") {
            braces = [`${prefix(name, tag, kind === "weakmap" ? "WeakMap" : "WeakSet")}{`, "}"];
            output.push("<items unknown>");
        } else if (kind === "function") {
            base = functionBase(value, name);
            keys = keys.filter((key) => key !== "prototype");
            if (keys.length === 0) {
                ctx.seen.pop();
                return base;
            }
            braces = ["{", "}"];
        } else if (kind === "regexp") {
            base = RegExp.prototype.toString.call(value);
            if (keys.length === 0) {
                ctx.seen.pop();
                return base;
            }
            braces = ["{", "}"];
        } else if (kind === "date") {
            base = Number.isNaN(value.getTime()) ? "Invalid Date" : value.toISOString();
            if (keys.length === 0) {
                ctx.seen.pop();
                return base;
            }
            braces = ["{", "}"];
        } else if (kind === "error") {
            const stack = typeof value.stack === "string" && value.stack.length > 0 ? value.stack
                : `${value.name}: ${value.message}`;
            base = stack.includes(value.message ?? "") ? stack : `${value.name}: ${value.message}\n${stack}`;
            keys = keys.filter((key) => key !== "stack" && key !== "message");
            if ("cause" in value && !keys.includes("cause")) {
                extras.push(`[cause]: ${formatValue(ctx, value.cause, level + 1)}`);
            }
            if (keys.length === 0 && extras.length === 0) {
                ctx.seen.pop();
                return base;
            }
            braces = ["{", "}"];
        } else if (kind === "promise") {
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
        } else if (kind === "arraybuffer") {
            braces = [`${prefix(name, tag, "ArrayBuffer")}{`, "}"];
            output.push(`[Uint8Contents]: <${hexBytes(new Uint8Array(value), ctx.maxArrayLength)}>`,
                `[byteLength]: ${formatNumber(value.byteLength)}`);
        } else if (kind === "dataview") {
            braces = [`${prefix(name, tag, "DataView")}{`, "}"];
            output.push(`[byteLength]: ${value.byteLength}`, `[byteOffset]: ${value.byteOffset}`,
                `[buffer]: ${formatValue(ctx, value.buffer, level + 1)}`);
        } else if (kind.startsWith("boxed:")) {
            const primitive = natives.primitiveOf(value);
            const label = kind.slice("boxed:".length);
            base = `[${label}: ${formatPrimitive({ ...ctx, maxStringLength: Infinity }, primitive)}]`;
            if (label === "String") {
                keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key);
            }
            if (keys.length === 0) {
                ctx.seen.pop();
                return base;
            }
            braces = ["{", "}"];
        } else if (kind === "arguments") {
            isArrayLike = true;
            braces = ["[Arguments] [", "]"];
            output = formatArray(ctx, value, level);
            keys = keys.filter((key) => typeof key !== "string" || String(key >>> 0) !== key);
        } else if (kind === "module") {
            braces = ["[Module: null prototype] {", "}"];
        } else {
            const label = name === "Object" ? (tag !== "" ? `Object [${tag}] ` : "") : prefix(name, tag, "Object");
            braces = [`${label}{`, "}"];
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

    function isBelowBreakLength(ctx, output, start, base) {
        let total = output.length + start;
        if (total + output.length > ctx.breakLength) {
            return false;
        }
        for (const entry of output) {
            total += entry.length;
            if (total > ctx.breakLength) {
                return false;
            }
        }
        return base === "" || !base.includes("\n");
    }

    function groupArrayElements(ctx, output, value) {
        let totalLength = 0;
        let maxLength = 0;
        let outputLength = output.length;
        if (ctx.maxArrayLength < output.length) {
            outputLength -= 1;
        }
        const separatorSpace = 2;
        const dataLen = [];
        for (let index = 0; index < outputLength; index += 1) {
            const length = output[index].length;
            dataLen.push(length);
            totalLength += length + separatorSpace;
            maxLength = Math.max(maxLength, length);
        }
        const actualMax = maxLength + separatorSpace;
        if (actualMax * 3 + ctx.indentationLvl < ctx.breakLength
            && (totalLength / actualMax > 5 || maxLength <= 6)) {
            const averageBias = Math.sqrt(actualMax - totalLength / output.length);
            const biasedMax = Math.max(actualMax - 3 - averageBias, 1);
            const columns = Math.min(Math.round(Math.sqrt(2.5 * biasedMax * outputLength) / biasedMax),
                Math.floor((ctx.breakLength - ctx.indentationLvl) / actualMax), ctx.compact * 4, 15);
            if (columns <= 1) {
                return output;
            }
            const maxLineLength = [];
            for (let column = 0; column < columns; column += 1) {
                let lineLength = 0;
                for (let index = column; index < output.length; index += columns) {
                    lineLength = Math.max(lineLength, dataLen[index] ?? 0);
                }
                maxLineLength.push(lineLength + separatorSpace);
            }
            const numeric = value !== undefined && Array.from({ length: outputLength }, (_, index) => value[index])
                .every((item) => typeof item === "number" || typeof item === "bigint");
            const grouped = [];
            for (let row = 0; row < outputLength; row += columns) {
                const max = Math.min(row + columns, outputLength);
                let line = "";
                let index = row;
                for (; index < max - 1; index += 1) {
                    const cell = `${output[index]}, `;
                    line += numeric ? cell.padStart(maxLineLength[index - row]) : cell.padEnd(maxLineLength[index - row]);
                }
                line += numeric ? output[index].padStart(maxLineLength[index - row] - separatorSpace) : output[index];
                grouped.push(line);
            }
            if (ctx.maxArrayLength < output.length) {
                grouped.push(output[outputLength]);
            }
            return grouped;
        }
        return output;
    }

    function reduceToSingleString(ctx, output, base, braces, isArrayLike, level, value) {
        let entries = output;
        if (isArrayLike && output.length > 6) {
            entries = groupArrayElements(ctx, output, value);
        }
        if (ctx.currentDepth - level < ctx.compact && entries.length === output.length) {
            const start = entries.length + ctx.indentationLvl + braces[0].length + base.length + 10;
            if (isBelowBreakLength(ctx, entries, start, base)) {
                const joined = entries.join(", ");
                if (!joined.includes("\n")) {
                    return `${base ? `${base} ` : ""}${braces[0]} ${joined} ${braces[1]}`;
                }
            }
        }
        const indentation = `\n${" ".repeat(ctx.indentationLvl)}`;
        return `${base ? `${base} ` : ""}${braces[0]}${indentation}  ${entries.join(`,${indentation}  `)}${indentation}`
            + braces[1];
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
