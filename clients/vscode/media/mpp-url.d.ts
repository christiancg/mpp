/// <reference lib="dom" />

declare namespace mppUrl {
    type ParsedQuery = Record<string, string | string[]>;
    interface UrlObject {
        protocol?: string | null;
        slashes?: boolean | null;
        auth?: string | null;
        host?: string | null;
        port?: string | number | null;
        hostname?: string | null;
        hash?: string | null;
        search?: string | null;
        query?: string | ParsedQuery | null;
        pathname?: string | null;
        path?: string | null;
        href?: string | null;
    }
    class Url {
        protocol: string | null;
        slashes: boolean | null;
        auth: string | null;
        host: string | null;
        port: string | null;
        hostname: string | null;
        hash: string | null;
        search: string | null;
        query: string | ParsedQuery | null;
        pathname: string | null;
        path: string | null;
        href: string | null;
        format(): string;
        resolve(to: string): string;
    }
    interface UrlWithParsedQuery extends Url {
        query: ParsedQuery;
    }
    interface UrlWithStringQuery extends Url {
        query: string | null;
    }
    interface FormatOptions {
        auth?: boolean;
        fragment?: boolean;
        search?: boolean;
    }
    interface HttpOptions {
        protocol: string;
        hostname: string;
        hash: string;
        search: string;
        pathname: string;
        path: string;
        href: string;
        port?: number;
        auth?: string;
    }
    const URL: typeof globalThis.URL;
    type URL = globalThis.URL;
    const URLSearchParams: typeof globalThis.URLSearchParams;
    type URLSearchParams = globalThis.URLSearchParams;
    function parse(input: string, parseQueryString: true, slashesDenoteHost?: boolean): UrlWithParsedQuery;
    function parse(input: string, parseQueryString?: false, slashesDenoteHost?: boolean): UrlWithStringQuery;
    function format(url: string | UrlObject): string;
    function format(url: URL, options?: FormatOptions): string;
    function resolve(from: string, to: string): string;
    function resolveObject(from: string, to: string): Url;
    function fileURLToPath(url: string | URL): string;
    function pathToFileURL(path: string): URL;
    function urlToHttpOptions(url: URL): HttpOptions;
    function domainToASCII(domain: string): string;
    function domainToUnicode(domain: string): string;
}

declare module "url" {
    export = mppUrl;
}

declare module "node:url" {
    export = mppUrl;
}

declare namespace mppQuerystring {
    type ParsedQuery = Record<string, string | string[]>;
    type StringifiableValue = string | number | bigint | boolean | null | undefined;
    interface ParseOptions {
        maxKeys?: number;
        decodeURIComponent?: (text: string) => string;
    }
    interface StringifyOptions {
        encodeURIComponent?: (text: string) => string;
    }
    function parse(text: string, separator?: string, equals?: string, options?: ParseOptions): ParsedQuery;
    function decode(text: string, separator?: string, equals?: string, options?: ParseOptions): ParsedQuery;
    function stringify(
        object: Record<string, StringifiableValue | readonly StringifiableValue[]>,
        separator?: string,
        equals?: string,
        options?: StringifyOptions,
    ): string;
    function encode(
        object: Record<string, StringifiableValue | readonly StringifiableValue[]>,
        separator?: string,
        equals?: string,
        options?: StringifyOptions,
    ): string;
    function escape(text: string): string;
    function unescape(text: string): string;
    function unescapeBuffer(text: string): string;
}

declare module "querystring" {
    export = mppQuerystring;
}

declare module "node:querystring" {
    export = mppQuerystring;
}
