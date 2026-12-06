package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class HeadersTest {

    @Test
    public void test_names_are_case_insensitive_and_values_combine() {
        assertEquals("text/html|a, b|true|false|null|x", text("""
                const h = new Headers({ "Content-Type": "text/html" });
                h.append("X-Tag", "a");
                h.append("x-tag", " b ");
                h.set("X-Only", "x");
                h.append("Gone", "1");
                h.delete("GONE");
                return [h.get("content-type"), h.get("X-TAG"), h.has("x-only"), h.has("gone"), String(h.get("missing")),
                    h.get("x-only")].join("|");
                """));
    }

    @Test
    public void test_iteration_is_sorted_and_combined_but_keeps_set_cookies_apart() {
        assertEquals("a=1|b=2, 3|set-cookie=s=1|set-cookie=t=2||s=1;t=2|a,b,set-cookie,set-cookie",
                text("""
                        const h = new Headers([["b", "2"], ["Set-Cookie", "s=1"], ["a", "1"], ["b", "3"], ["set-cookie", "t=2"]]);
                        const seen = [];
                        h.forEach((value, name) => seen.push(name));
                        return [...[...h].map(([k, v]) => k + "=" + v), "", h.getSetCookie().join(";"), seen.join()].join("|");
                        """));
        assertEquals("k=v",
                text("return [...new Headers(new Headers({ k: 'v' })).entries()].map(e => e.join('=')).join();"));
    }

    @Test
    public void test_invalid_names_and_values_are_type_errors() {
        assertEquals("TypeError: Invalid header name: 'bad name'", error("new Headers({ 'bad name': 'x' })"));
        assertEquals("TypeError: Invalid header value: it contains a NUL, CR or LF character",
                error("new Headers().set('x', 'a\\nb')"));
        assertEquals("TypeError: Headers: each pair must have exactly two items", error("new Headers([['a']])"));
    }
}
