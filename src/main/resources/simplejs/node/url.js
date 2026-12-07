import querystring from "querystring";

export default () => {
    const PROTOCOL = /^([a-z0-9.+-]+:)/i;
    const SLASHED = new Set(["http:", "https:", "ftp:", "gopher:", "file:", "ws:", "wss:"]);

    function codedError(Kind, code, message) {
        const error = new Kind(message);
        error.code = code;
        return error;
    }

    function toUrl(value) {
        if (typeof value === "string") {
            return new URL(value);
        }
        if (value instanceof URL) {
            return value;
        }
        throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
            'The "path" argument must be of type string or an instance of URL');
    }

    function fileURLToPath(value) {
        const url = toUrl(value);
        if (url.protocol !== "file:") {
            throw codedError(TypeError, "ERR_INVALID_URL_SCHEME", "The URL must be of scheme file");
        }
        if (url.hostname !== "") {
            throw codedError(TypeError, "ERR_INVALID_FILE_URL_HOST",
                'File URL host must be "localhost" or empty on linux');
        }
        if (/%2f/i.test(url.pathname)) {
            throw codedError(TypeError, "ERR_INVALID_FILE_URL_PATH",
                "File URL path must not include encoded / characters");
        }
        return decodeURIComponent(url.pathname);
    }

    function pathToFileURL(path) {
        const absolute = path.startsWith("/") ? path : `/${path}`;
        const encoded = absolute.replace(/%/g, "%25").replace(/\\/g, "%5C").replace(/\n/g, "%0A")
            .replace(/\r/g, "%0D").replace(/\t/g, "%09").replace(/#/g, "%23").replace(/\?/g, "%3F");
        return new URL(`file://${encoded}`);
    }

    function urlToHttpOptions(url) {
        const options = {
            protocol: url.protocol,
            hostname: url.hostname.startsWith("[") ? url.hostname.slice(1, -1) : url.hostname,
            hash: url.hash,
            search: url.search,
            pathname: url.pathname,
            path: `${url.pathname || ""}${url.search || ""}`,
            href: url.href,
        };
        if (url.port !== "") {
            options.port = Number(url.port);
        }
        if (url.username || url.password) {
            options.auth = `${decodeURIComponent(url.username)}:${decodeURIComponent(url.password)}`;
        }
        return options;
    }

    function domainToASCII(domain) {
        try {
            return new URL(`https://${domain}`).hostname;
        } catch {
            return "";
        }
    }

    function decodePunycode(input) {
        const base = 36;
        const output = [];
        const delimiter = input.lastIndexOf("-");
        for (let index = 0; index < Math.max(delimiter, 0); index += 1) {
            output.push(input.charCodeAt(index));
        }
        let n = 128;
        let bias = 72;
        let i = 0;
        for (let position = delimiter >= 0 ? delimiter + 1 : 0; position < input.length;) {
            const old = i;
            let w = 1;
            for (let k = base; ; k += base) {
                const code = input.charCodeAt(position++);
                const digit = code - 48 < 10 ? code - 22 : code - 65 < 26 ? code - 65 : code - 97 < 26 ? code - 97 : base;
                i += digit * w;
                const t = k <= bias ? 1 : k >= bias + 26 ? 26 : k - bias;
                if (digit < t) {
                    break;
                }
                w *= base - t;
            }
            const length = output.length + 1;
            let delta = old === 0 ? Math.floor((i - old) / 700) : Math.floor((i - old) / 2);
            delta += Math.floor(delta / length);
            let k = 0;
            while (delta > 455) {
                delta = Math.floor(delta / 35);
                k += base;
            }
            bias = k + Math.floor(36 * delta / (delta + 38));
            n += Math.floor(i / length);
            i %= length;
            output.splice(i++, 0, n);
        }
        return String.fromCodePoint(...output);
    }

    function domainToUnicode(domain) {
        const ascii = domainToASCII(domain);
        if (ascii === "") {
            return "";
        }
        return ascii.split(".").map((label) => label.startsWith("xn--") ? decodePunycode(label.slice(4)) : label)
            .join(".");
    }

    class Url {
        constructor() {
            this.protocol = null;
            this.slashes = null;
            this.auth = null;
            this.host = null;
            this.port = null;
            this.hostname = null;
            this.hash = null;
            this.search = null;
            this.query = null;
            this.pathname = null;
            this.path = null;
            this.href = null;
        }

        format() {
            return format(this);
        }

        resolve(relative) {
            return resolve(this.href, relative);
        }
    }

    function parse(input, parseQueryString = false, slashesDenoteHost = false) {
        if (input instanceof Url) {
            return input;
        }
        if (typeof input !== "string") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "url" argument must be of type string');
        }
        const url = new Url();
        let rest = input.trim().replace(/\\/g, "/");
        const hashAt = rest.indexOf("#");
        if (hashAt >= 0) {
            url.hash = rest.slice(hashAt);
            rest = rest.slice(0, hashAt);
        }
        const queryAt = rest.indexOf("?");
        if (queryAt >= 0) {
            url.search = rest.slice(queryAt);
            url.query = rest.slice(queryAt + 1);
            rest = rest.slice(0, queryAt);
        } else if (parseQueryString) {
            url.search = "";
            url.query = {};
        }
        if (parseQueryString && typeof url.query === "string") {
            url.query = querystring.parse(url.query);
        }
        const protocol = PROTOCOL.exec(rest);
        if (protocol !== null) {
            url.protocol = protocol[1].toLowerCase();
            rest = rest.slice(protocol[1].length);
        }
        if ((slashesDenoteHost || protocol !== null) && rest.startsWith("//")
            && !(url.protocol === "javascript:")) {
            url.slashes = true;
            rest = rest.slice(2);
            const end = rest.indexOf("/");
            let authority = end >= 0 ? rest.slice(0, end) : rest;
            rest = end >= 0 ? rest.slice(end) : "";
            const at = authority.lastIndexOf("@");
            if (at >= 0) {
                url.auth = decodeURIComponent(authority.slice(0, at));
                authority = authority.slice(at + 1);
            }
            const port = /:(\d*)$/.exec(authority);
            if (port !== null) {
                if (port[1] !== "") {
                    url.port = port[1];
                }
                authority = authority.slice(0, port.index);
            }
            url.hostname = authority.toLowerCase();
            url.host = url.port === null ? url.hostname : `${url.hostname}:${url.port}`;
        }
        if (rest !== "" || url.slashes && SLASHED.has(url.protocol)) {
            url.pathname = rest === "" ? "/" : rest;
        }
        url.path = (url.pathname ?? "") + (url.search ?? "") || null;
        url.href = format(url);
        return url;
    }

    function format(object, options = {}) {
        if (typeof object === "string") {
            return format(parse(object));
        }
        if (object instanceof URL) {
            const copy = new URL(object.href);
            if (options.auth === false) {
                copy.username = "";
                copy.password = "";
            }
            if (options.search === false) {
                copy.search = "";
            }
            if (options.fragment === false) {
                copy.hash = "";
            }
            return copy.href;
        }
        let auth = object.auth ? `${encodeURIComponent(object.auth).replace(/%3A/i, ":")}@` : "";
        let protocol = object.protocol || "";
        if (protocol && !protocol.endsWith(":")) {
            protocol += ":";
        }
        let host = "";
        if (object.host) {
            host = auth + object.host;
        } else if (object.hostname) {
            const name = object.hostname.includes(":") ? `[${object.hostname}]` : object.hostname;
            host = auth + name + (object.port ? `:${object.port}` : "");
        }
        auth = "";
        let pathname = object.pathname || "";
        let search = object.search || "";
        if (!search && object.query && typeof object.query === "object") {
            const text = querystring.stringify(object.query);
            search = text ? `?${text}` : "";
        } else if (!search && typeof object.query === "string" && object.query) {
            search = `?${object.query}`;
        }
        if (search && !search.startsWith("?")) {
            search = `?${search}`;
        }
        let hash = object.hash || "";
        if (hash && !hash.startsWith("#")) {
            hash = `#${hash}`;
        }
        const slashes = object.slashes || SLASHED.has(protocol);
        if (slashes || host) {
            host = `//${host}`;
            if (pathname && !pathname.startsWith("/")) {
                pathname = `/${pathname}`;
            }
        }
        pathname = pathname.replace(/[?#]/g, encodeURIComponent);
        search = search.replace("#", "%23");
        return protocol + host + auth + pathname + search + hash;
    }

    function resolve(from, to) {
        for (const value of [from, to]) {
            if (typeof value !== "string") {
                const error = new TypeError(`The "url" argument must be of type string. Received type ${typeof value}`);
                error.code = "ERR_INVALID_ARG_TYPE";
                throw error;
            }
        }
        const base = new URL(from, "resolve://");
        const resolved = new URL(to, base);
        if (resolved.protocol === "resolve:") {
            const { pathname, search, hash } = resolved;
            const relative = !from.startsWith("/");
            return (relative ? pathname.slice(1) : pathname) + search + hash;
        }
        return resolved.toString();
    }

    return {
        URL,
        URLSearchParams,
        Url,
        parse,
        format,
        resolve,
        resolveObject: (from, to) => parse(resolve(from, to)),
        fileURLToPath,
        pathToFileURL,
        urlToHttpOptions,
        domainToASCII,
        domainToUnicode,
    };
};
