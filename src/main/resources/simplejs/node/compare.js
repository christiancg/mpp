function createComparisons(natives) {
    const LOOSE = 0;
    const PARTIAL = 1;
    const STRICT = 2;
    const tagOf = (value) => Object.prototype.toString.call(value);
    const own = (value, key) => Object.prototype.hasOwnProperty.call(value, key);
    const isEnumerable = (value, key) => Object.prototype.propertyIsEnumerable.call(value, key);

    function looselyEqual(a, b) {
        // noinspection EqualityComparisonWithCoercionJS
        return a == b || (Number.isNaN(a) && Number.isNaN(b));
    }

    function isPrimitive(value) {
        return value === null || (typeof value !== "object" && typeof value !== "function");
    }

    function inner(a, b, mode, memo) {
        if (a === b) {
            return a !== 0 || Object.is(a, b) || mode === LOOSE;
        }
        if (mode !== LOOSE) {
            if (typeof a === "number") {
                return Number.isNaN(a) && Number.isNaN(b);
            }
            if (typeof a !== "object" || typeof b !== "object" || a === null || b === null) {
                return false;
            }
        } else {
            if (a === null || typeof a !== "object") {
                return (b === null || typeof b !== "object") && looselyEqual(a, b);
            }
            if (b === null || typeof b !== "object") {
                return false;
            }
        }
        return objects(a, b, mode, memo);
    }

    function objects(a, b, mode, memo) {
        if (mode === STRICT && Object.getPrototypeOf(a) !== Object.getPrototypeOf(b)) {
            return false;
        }
        const kind = natives.kindOf(a);
        if (kind !== natives.kindOf(b) || tagOf(a) !== tagOf(b)) {
            return false;
        }
        let pairs = memo.get(a);
        if (pairs !== undefined && pairs.has(b)) {
            return true;
        }
        if (pairs === undefined) {
            pairs = new Set();
            memo.set(a, pairs);
        }
        pairs.add(b);
        const same = sameInternals(a, b, kind, mode, memo) && sameKeys(a, b, kind, mode, memo);
        pairs.delete(b);
        return same;
    }

    function sameInternals(a, b, kind, mode, memo) {
        if (kind.startsWith("value:")) {
            return String(a) === String(b);
        }
        if (kind.startsWith("boxed:")) {
            return Object.is(natives.primitiveOf(a), natives.primitiveOf(b));
        }
        switch (kind) {
            case "array":
                return a.length === b.length || (mode === PARTIAL && a.length > b.length);
            case "date": {
                const left = a.getTime();
                const right = b.getTime();
                return left === right || (Number.isNaN(left) && Number.isNaN(right));
            }
            case "regexp":
                return a.source === b.source && a.flags === b.flags && a.lastIndex === b.lastIndex;
            case "error":
                return sameErrorField(a, b, "message", mode, memo) && sameErrorField(a, b, "name", mode, memo)
                    && sameErrorField(a, b, "cause", mode, memo) && sameErrorField(a, b, "errors", mode, memo)
                    && (own(a, "cause") === own(b, "cause") || (mode === PARTIAL && !own(b, "cause")));
            case "typedarray":
            case "arraybuffer":
            case "dataview":
                return sameBytes(a, b, kind, mode);
            case "map":
                return sizesFit(a, b, mode) && sameMaps(a, b, mode, memo);
            case "set":
                return sizesFit(a, b, mode) && sameSets(a, b, mode, memo);
            case "weakmap":
            case "weakset":
            case "promise":
                return false;
            default:
                return true;
        }
    }

    function sameErrorField(a, b, key, mode, memo) {
        if (isEnumerable(b, key)) {
            return true;
        }
        if (mode === PARTIAL && (b[key] === undefined || (key === "message" && b[key] === ""))) {
            return true;
        }
        return inner(a[key], b[key], mode, memo);
    }

    function sizesFit(a, b, mode) {
        return a.size === b.size || (mode === PARTIAL && a.size > b.size);
    }

    function bytesOf(value, kind) {
        if (kind === "arraybuffer") {
            return new Uint8Array(value);
        }
        return new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
    }

    function sameBytes(a, b, kind, mode) {
        if (mode === LOOSE && kind === "typedarray" && /Float(16|32|64)Array/.test(tagOf(a))) {
            return a.length === b.length && Array.prototype.every.call(a, (item, index) => item === b[index]);
        }
        const left = bytesOf(a, kind);
        const right = bytesOf(b, kind);
        if (mode === PARTIAL && left.length !== right.length) {
            return isSubsequence(left, right, (x, y) => x === y);
        }
        return left.length === right.length && left.every((byte, index) => byte === right[index]);
    }

    function isSubsequence(longer, shorter, same) {
        let position = 0;
        for (let index = 0; index < shorter.length; index += 1) {
            while (position < longer.length && !same(longer[position], shorter[index])) {
                position += 1;
            }
            if (position >= longer.length) {
                return false;
            }
            position += 1;
        }
        return true;
    }

    function takeMatch(pool, matches) {
        const index = pool.findIndex(matches);
        if (index < 0) {
            return false;
        }
        pool.splice(index, 1);
        return true;
    }

    function sameSets(a, b, mode, memo) {
        const pool = [...a].filter((value) => !b.has(value));
        for (const value of b) {
            if (a.has(value)) {
                continue;
            }
            if (mode !== LOOSE && isPrimitive(value)) {
                return false;
            }
            if (!takeMatch(pool, (candidate) => inner(candidate, value, mode, memo))) {
                return false;
            }
        }
        return true;
    }

    function sameMaps(a, b, mode, memo) {
        const pool = [...a].filter(([key]) => !b.has(key));
        for (const [key, value] of b) {
            if (a.has(key)) {
                if (inner(a.get(key), value, mode, memo)) {
                    continue;
                }
                if (mode !== LOOSE) {
                    return false;
                }
            } else if (mode !== LOOSE && isPrimitive(key)) {
                return false;
            }
            if (!takeMatch(pool, ([candidate, item]) => inner(candidate, key, mode, memo)
                && inner(item, value, mode, memo))) {
                return false;
            }
        }
        return true;
    }

    function keysOf(value, mode) {
        const keys = Object.keys(value);
        if (mode === LOOSE) {
            return keys;
        }
        return [...keys, ...Object.getOwnPropertySymbols(value).filter((symbol) => isEnumerable(value, symbol))];
    }

    function sameKeys(a, b, kind, mode, memo) {
        if (kind === "array" && mode === PARTIAL) {
            const extra = keysOf(b, mode).filter((key) => typeof key === "symbol" || !/^(0|[1-9]\d*)$/.test(key));
            return extra.every((key) => isEnumerable(a, key) && inner(a[key], b[key], mode, memo))
                && isSubsequence(arrayItems(a), arrayItems(b), (x, y) => inner(x, y, mode, memo));
        }
        const keysB = keysOf(b, mode);
        if (mode !== PARTIAL && keysOf(a, mode).length !== keysB.length) {
            return false;
        }
        const typed = kind === "typedarray";
        return keysB.every((key) => (typed && typeof key === "string" && /^(0|[1-9]\d*)$/.test(key))
            || (isEnumerable(a, key) && inner(a[key], b[key], mode, memo)));
    }

    function arrayItems(array) {
        return Object.keys(array).filter((key) => /^(0|[1-9]\d*)$/.test(key)).map((key) => array[key]);
    }

    return {
        looselyEqual,
        isDeepEqual: (a, b) => inner(a, b, LOOSE, new Map()),
        isDeepStrictEqual: (a, b) => inner(a, b, STRICT, new Map()),
        isPartialStrictEqual: (a, b) => inner(a, b, PARTIAL, new Map()),
    };
}
