package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class UrlTest {

    @SuppressWarnings("HttpUrlsUsage")
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            https://user:pa ss@EXAMPLE.com:443/a/./b/../c?q=1 2#f g || https://user:pa%20ss@example.com/a/c?q=1%202#f%20g
            ../x?y#z | http://h/a/b/c | http://h/a/x?y#z
            //other/p | https://h/a | https://other/p
            ?only | http://h/a/b?old#frag | http://h/a/b?only
            #only | http://h/a/b?q | http://h/a/b?q#only
            HTTP://[::FFFF:192.168.0.1]:8080/ || http://[::ffff:c0a8:1]:8080/
            http://[2001:db8:0:0:0:0:0:1]/ || http://[2001:db8::1]/
            http://0x7f.1/ || http://127.0.0.1/
            http://3232235521/ || http://192.168.0.1/
            http://0300.0250.0.1/ || http://192.168.0.1/
            http://münchen.de/ || http://xn--mnchen-3ya.de/
            http://ex%41mple.com/ || http://example.com/
            file:///C:/x/../y || file:///C:/y
            file://localhost/etc/passwd || file:///etc/passwd
            file:c:\\\\dir\\\\file.txt || file:///c:/dir/file.txt
            mailto:Joe@Example.com || mailto:Joe@Example.com
            data:text/plain,hi there || data:text/plain,hi there
            non-spec:/.//p || non-spec:/.//p
            http://a/%2e%2E/b/%2e/c || http://a/b/c
            http://a/b c/d{e}^ || http://a/b%20c/d%7Be%7D%5E
            http://a/?a=b'c d || http://a/?a=b%27c%20d
            x://a/?a=b'c || x://a/?a=b'c
            ws://h:80/ || ws://h/
            https://h:0443/ || https://h/
            http://h:8080 || http://h:8080/
            \\t http://h/a\\nb \\u0000 || http://h/ab
            """)
    public void test_parsing_matches_the_url_standard(String input, String base, String expected) {
        final var source = "return new URL(" + literal(input) + (base == null ? "" : ", " + literal(base)) + ").href;";
        assertEquals(expected, text(source));
    }

    private static String literal(String text) {
        return "'" + text.replace("'", "\\'") + "'";
    }

    @Test
    public void test_components_and_origin() {
        assertEquals("https:|u|p|h.example:8443|h.example|8443|/a/b|?x=1|#f|https://h.example:8443", text("""
                const u = new URL("https://u:p@H.example:8443/a/b?x=1#f");
                return [u.protocol, u.username, u.password, u.host, u.hostname, u.port, u.pathname, u.search, u.hash,
                    u.origin].join("|");
                """));
        assertEquals("null||Joe@Example.com|null", text("""
                const u = new URL("mailto:Joe@Example.com");
                return [u.origin, u.host, u.pathname, new URL("file:///x").origin].join("|");
                """));
        assertEquals("https://h", text("return new URL('blob:https://h/uuid').origin;"));
    }

    @SuppressWarnings("HttpUrlsUsage")
    @Test
    public void test_invalid_urls_throw_and_can_parse_says_no() {
        assertEquals("TypeError: Invalid URL", error("new URL('http://exa mple.com')"));
        assertEquals("TypeError: Invalid URL", error("new URL('http://[1::2::3]/')"));
        assertEquals("TypeError: Invalid URL", error("new URL('relative/path')"));
        assertEquals("TypeError: Invalid URL", error("new URL('http://192.168.0.257/')"));
        assertEquals("TypeError: Invalid URL", error("new URL('http://h:65536/')"));
        assertEquals("TypeError: Invalid URL", error("new URL('x', 'not a base')"));
        assertEquals("TypeError: Invalid URL", error("new URL('https://')"));
        assertEquals("false|true|http://h/x|null", text("""
                return [URL.canParse("nope"), URL.canParse("x", "http://h/"), URL.parse("x", "http://h/").href,
                    String(URL.parse("nope"))].join("|");
                """));
        assertEquals("TypeError: Constructor URL requires 'new'", error("URL('http://h/')"));
    }

    @Test
    public void test_setters_follow_the_state_override_rules() {
        assertEquals("http://a%40b:s@other:81/a%20b?x=1&y=2#frag", text("""
                const u = new URL("https://h/");
                u.protocol = "http";
                u.protocol = "mailto";
                u.host = "other:81";
                u.username = "a@b";
                u.password = "s";
                u.pathname = "/a b";
                u.search = "?x=1&y=2";
                u.hash = "frag";
                return u.href;
                """));
        assertEquals("https://new.example/|443|8080|https://x.y:8080/|bad", text("""
                const u = new URL("https://h/");
                u.port = "443";
                const defaultPort = u.port === "" ? "443" : "kept";
                u.port = "8080";
                const port = u.port;
                u.hostname = "x.y";
                u.hostname = "bad host:1";
                const set = u.href;
                u.href = "https://new.example/";
                let thrown = "";
                try { u.href = "nope"; } catch (e) { thrown = "bad"; }
                return [u.href, defaultPort, port, set, thrown].join("|");
                """));
        assertEquals("|https://h/p|", text("""
                const u = new URL("https://h/p?q#f");
                u.search = "";
                u.hash = "";
                return [u.search, u.href, u.hash].join("|");
                """));
    }

    @Test
    public void test_search_params_and_the_url_stay_in_sync() {
        assertEquals("2|?x=1&y=2&z=3+4|?x=9|9|null", text("""
                const u = new URL("https://h/?x=1&y=2");
                const params = u.searchParams;
                const y = params.get("y");
                params.append("z", "3 4");
                const appended = u.search;
                u.search = "x=9";
                const same = u.searchParams === params;
                return [y, appended, u.search, params.get("x"), same ? String(params.get("y")) : "lost"].join("|");
                """));
        assertEquals("https://h/",
                text("const u = new URL('https://h/?a=1'); u.searchParams.delete('a'); return u.href;"));
    }

    @Test
    public void test_serialization_and_subclassing() {
        assertEquals("{\"u\":\"https://h/x\"}|https://h/x|true|true|[object URL]", text("""
                class Link extends URL {
                    get label() { return "link:" + this.pathname; }
                }
                const link = new Link("/x", "https://h");
                return [JSON.stringify({ u: new URL("https://h/x") }), String(link), link instanceof URL,
                    link.label === "link:/x", Object.prototype.toString.call(link)].join("|");
                """));
        assertEquals("TypeError: URL.prototype.href called on an incompatible receiver",
                error("Object.getOwnPropertyDescriptor(URL.prototype, 'href').get.call({})"));
    }
}
