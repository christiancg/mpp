package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeUrlQuerystringTest {
    @Test
    public void test_querystring_parses_duplicates_plus_signs_and_bare_keys() {
        assertRun(
                "[{\"a\":[\"1\",\"2\"],\"b\":\"x y\",\"c\":\" plus \",\"d\":\"\",\"\":\"e\"},{\"a\":\"1\",\"b\":\"2\""
                        + "},[\"a\",\"b\"],null,{}]",
                """
                        import qs from "querystring";
                        return JSON.stringify([{ ...qs.parse("a=1&b=x%20y&a=2&c=+plus+&d&=e") }, { ...qs.parse("a:1;b:2", ";", ":") },
                            Object.keys(qs.parse("a=1&b=2&c=3", null, null, { maxKeys: 2 })), Object.getPrototypeOf(qs.parse("a=1")),
                            { ...qs.parse("") }]);
                        """);
    }

    @Test
    public void test_querystring_stringifies_arrays_and_primitives() {
        assertRun("[\"a=1&a=2&b=x%20y&c=true&d=&e=&f=1&g=\",\"a:1;b:2\",\"\",\"%C3%A4%20k=%C3%A9" + "\"]",
                """
                        import qs from "node:querystring";
                        return JSON.stringify([qs.stringify({ a: [1, 2], b: "x y", c: true, d: null, e: undefined, f: 1n, g: NaN }),
                            qs.stringify({ a: 1, b: 2 }, ";", ":"), qs.stringify("nope"), qs.encode({ "ä k": "é" })]);
                        """);
    }

    @Test
    public void test_querystring_escapes_and_unescapes_leniently() {
        assertRun("[\"%C3%A4%26%3D%20%2F\",\"€\",\"�%A\",\"100%\",\"%zz\"]",
                """
                        import qs from "querystring";
                        return JSON.stringify([qs.escape("ä&= /"), qs.unescape("%E2%82%AC"), qs.unescape("%E0%A4%A"), qs.unescape("100%"),
                            qs.unescape("%zz")]);
                        """);
    }

    @Test
    public void test_url_parse_splits_every_part_of_an_absolute_url() {
        assertRun(
                "[\"https:\",true,\"user:pw\",\"example.com:8080\",\"8080\",\"example.com\",\"#has"
                        + "h\",\"?query=string\",\"query=string\",\"/p/a/t/h\",\"/p/a/t/h?query=string\",\""
                        + "https://user:pw@example.com:8080/p/a/t/h?query=string#hash\"]",
                """
                        import url from "url";
                        const parsed = url.parse("https://user:pw@Example.com:8080/p/a/t/h?query=string#hash");
                        return JSON.stringify([parsed.protocol, parsed.slashes, parsed.auth, parsed.host, parsed.port, parsed.hostname,
                            parsed.hash, parsed.search, parsed.query, parsed.pathname, parsed.path, parsed.href]);
                        """);
    }

    @Test
    public void test_url_parse_handles_query_objects_and_relative_urls() {
        assertRun(
                "[{\"x\":[\"1\",\"2\"],\"y\":\"\"},\"?x=1&x=2&y=\",\"some/path\",\"q\",\"host.com\",\"/p\","
                        + "\"mailto:a@b.c\"]",
                """
                        import url from "url";
                        const withQuery = url.parse("/a?x=1&x=2&y=", true);
                        const relative = url.parse("some/path?q");
                        const protocolRelative = url.parse("//host.com/p", false, true);
                        return JSON.stringify([{ ...withQuery.query }, withQuery.search, relative.pathname, relative.query,
                            protocolRelative.host, protocolRelative.pathname, url.parse("mailto:a@b.c").href]);
                        """);
    }

    @Test
    @SuppressWarnings("HttpUrlsUsage")
    public void test_url_format_builds_from_parts_and_url_objects() {
        assertRun(
                "[\"https://example.com/x?a=1\",\"http://a.com:81/p?q=1#h\",\"http://a.com/b"
                        + "?c\",\"https://a.com/x\",\"http://example.com/x\"]",
                """
                        import url from "url";
                        const whatwg = new URL("https://u:p@a.com/x?y=1#z");
                        return JSON.stringify([url.format({ protocol: "https", hostname: "example.com", pathname: "/x", query: { a: 1 } }),
                            url.format({ protocol: "http:", host: "a.com:81", pathname: "p", search: "q=1", hash: "h" }),
                            url.format(url.parse("http://a.com/b?c")), url.format(whatwg, { auth: false, search: false, fragment: false }),
                            url.format("http://Example.com/x")]);
                        """);
    }

    @Test
    @SuppressWarnings("HttpUrlsUsage")
    public void test_url_resolve_follows_relative_references() {
        assertRun(
                "[\"http://a.com/d\",\"/one/two/four\",\"http://example.com/one\",\"http://exa"
                        + "mple.com/two\",\"https://other.org/x\",\"a/c\"]",
                """
                        import { resolve } from "url";
                        return JSON.stringify([resolve("http://a.com/b/c", "../d"), resolve("/one/two/three", "four"),
                            resolve("http://example.com/", "/one"), resolve("http://example.com/one", "/two"),
                            resolve("http://a.com/b", "https://other.org/x"), resolve("a/b", "c")]);
                        """);
    }

    @Test
    public void test_url_converts_file_urls_and_paths() {
        assertRun(
                "[\"/tmp/a b.txt\",\"file:///tmp/a%20b%23c%3Fd\",\"ERR_INVALID_URL_SCHEME\",\""
                        + "::1\",8443,\"/p?q=1\",\"a:b\",\"https:\"]",
                """
                        import { fileURLToPath, pathToFileURL, urlToHttpOptions } from "node:url";
                        const options = urlToHttpOptions(new URL("https://a:b@[::1]:8443/p?q=1#h"));
                        let failure;
                        try { fileURLToPath("http://x/y"); } catch (error) { failure = error.code; }
                        return JSON.stringify([fileURLToPath("file:///tmp/a%20b.txt"), pathToFileURL("/tmp/a b#c?d").href, failure,
                            options.hostname, options.port, options.path, options.auth, options.protocol]);
                        """);
    }

    @Test
    public void test_url_converts_international_domains() {
        assertRun("[\"münchen.de\",\"xn--mnchen-3ya.de\",\"\",\"example.com\"]", """
                import url from "url";
                return JSON.stringify([url.domainToUnicode("xn--mnchen-3ya.de"), url.domainToASCII("münchen.de"),
                    url.domainToASCII("xn--iñvalid.com"), url.domainToUnicode("example.com")]);
                """);
    }

    @Test
    @SuppressWarnings("HttpUrlsUsage")
    public void test_url_reexports_the_whatwg_classes() {
        assertRun("[true,true,\"/b\"]",
                """
                        import { URL as NodeURL, URLSearchParams as Params } from "url";
                        return JSON.stringify([NodeURL === URL, Params === URLSearchParams, new NodeURL("http://a.com/b").pathname]);
                        """);
    }
}
