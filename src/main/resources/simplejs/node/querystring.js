export default () => {
    const HEX = /^[0-9a-fA-F]{2}$/;

    function escape(text) {
        return encodeURIComponent(typeof text === "string" ? text : `${text}`);
    }

    function decodeLeniently(text) {
        const bytes = [];
        let out = "";
        const flush = () => {
            if (bytes.length > 0) {
                out += new TextDecoder().decode(new Uint8Array(bytes));
                bytes.length = 0;
            }
        };
        for (let index = 0; index < text.length; index += 1) {
            const code = text.slice(index + 1, index + 3);
            if (text[index] === "%" && HEX.test(code)) {
                bytes.push(parseInt(code, 16));
                index += 2;
            } else {
                flush();
                out += text[index];
            }
        }
        flush();
        return out;
    }

    function unescape(text) {
        const source = `${text}`;
        try {
            return decodeURIComponent(source);
        } catch {
            return decodeLeniently(source);
        }
    }

    function unescapeBuffer(text, decodeSpaces = false) {
        if (typeof text !== "string") {
            const error = new TypeError(`The "string" argument must be of type string. Received type ${typeof text}`);
            error.code = "ERR_INVALID_ARG_TYPE";
            throw error;
        }
        const bytes = [];
        const encoded = new TextEncoder().encode(text);
        for (let index = 0; index < encoded.length; index += 1) {
            const code = String.fromCharCode(encoded[index + 1] ?? 0, encoded[index + 2] ?? 0);
            if (encoded[index] === 0x25 && HEX.test(code)) {
                bytes.push(parseInt(code, 16));
                index += 2;
            } else {
                bytes.push(decodeSpaces && encoded[index] === 0x2b ? 0x20 : encoded[index]);
            }
        }
        return Buffer.from(bytes);
    }

    function parse(text, separator = "&", equals = "=", options = undefined) {
        const { maxKeys = 1000, decodeURIComponent: decoder } = options ?? {};
        const result = Object.create(null);
        if (typeof text !== "string" || text.length === 0) {
            return result;
        }
        const sep = separator || "&";
        const eq = equals || "=";
        const decode = typeof decoder === "function" ? decoder : unescape;
        let pairs = text.split(sep);
        if (typeof maxKeys === "number" && maxKeys > 0 && pairs.length > maxKeys) {
            pairs = pairs.slice(0, maxKeys);
        }
        for (const pair of pairs) {
            if (pair.length === 0) {
                continue;
            }
            const at = pair.indexOf(eq);
            const rawKey = at >= 0 ? pair.slice(0, at) : pair;
            const rawValue = at >= 0 ? pair.slice(at + eq.length) : "";
            const key = decode(rawKey.replace(/\+/g, " "));
            const value = decode(rawValue.replace(/\+/g, " "));
            if (!(key in result)) {
                result[key] = value;
            } else if (Array.isArray(result[key])) {
                result[key].push(value);
            } else {
                result[key] = [result[key], value];
            }
        }
        return result;
    }

    function primitive(value) {
        switch (typeof value) {
            case "string":
                return value;
            case "number":
                return Number.isFinite(value) ? String(value) : "";
            case "bigint":
            case "boolean":
                return String(value);
            default:
                return "";
        }
    }

    function stringify(object, separator = "&", equals = "=", options = undefined) {
        const { encodeURIComponent: encoder } = options ?? {};
        if (object === null || typeof object !== "object") {
            return "";
        }
        const sep = separator || "&";
        const eq = equals || "=";
        const encode = typeof encoder === "function" ? encoder : escape;
        const parts = [];
        for (const key of Object.keys(object)) {
            const value = object[key];
            const name = encode(primitive(key)) + eq;
            if (Array.isArray(value)) {
                for (const item of value) {
                    parts.push(name + encode(primitive(item)));
                }
            } else {
                parts.push(name + encode(primitive(value)));
            }
        }
        return parts.join(sep);
    }

    return { parse, stringify, decode: parse, encode: stringify, escape, unescape, unescapeBuffer };
};
