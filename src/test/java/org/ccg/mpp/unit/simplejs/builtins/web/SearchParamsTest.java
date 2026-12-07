package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class SearchParamsTest {

    @Test
    public void test_construction_from_strings_records_and_pairs() {
        assertEquals("1,3|x=1&y=2|a=b&c=d|q=a+b%26c%3Dd%2F%C3%A9|a b&|0", text("""
                const fromString = new URLSearchParams("?a=1&b=2&a=3");
                const fromRecord = new URLSearchParams({ x: "1", y: 2 });
                const fromPairs = new URLSearchParams([["a", "b"], ["c", "d"]]);
                const encoded = new URLSearchParams();
                encoded.append("q", "a b&c=d/é");
                return [fromString.getAll("a").join(), fromRecord.toString(), fromPairs.toString(), encoded.toString(),
                    new URLSearchParams("q=a+b%26").get("q"), new URLSearchParams().size].join("|");
                """));
        assertEquals("a=1&b=2", text("return new URLSearchParams(new URLSearchParams('a=1&b=2')).toString();"));
        assertEquals("TypeError: URLSearchParams: each pair must have exactly two items",
                error("new URLSearchParams([['a', 'b', 'c']])"));
    }

    @Test
    public void test_mutation_methods() {
        assertEquals("a=9&b=2&c=4|true|false|false|b=2&c=4|a=1&a=0&b=2|3", text("""
                const p = new URLSearchParams("a=1&b=2&a=3");
                p.set("a", "9");
                p.append("c", "4");
                const afterSet = p.toString();
                const hasPair = p.has("c", "4");
                const hasWrongPair = p.has("c", "5");
                p.delete("a");
                const hasA = p.has("a");
                const afterDelete = p.toString();
                const sorted = new URLSearchParams("b=2&a=1&a=0");
                sorted.sort();
                return [afterSet, hasPair, hasWrongPair, hasA, afterDelete, sorted.toString(), sorted.size].join("|");
                """));
        assertEquals("a=2", text("const p = new URLSearchParams('a=1&a=2'); p.delete('a', '1'); return p.toString();"));
    }

    @Test
    public void test_iteration() {
        assertEquals("a=1;b=2|a,b|1,2|1:a,2:b|a=1;b=2|[object URLSearchParams Iterator]",
                text("""
                        const p = new URLSearchParams("a=1&b=2");
                        const seen = [];
                        p.forEach((value, key, self) => { if (self === p) seen.push(value + ":" + key); });
                        const pairs = [];
                        for (const [key, value] of p) pairs.push(key + "=" + value);
                        return [[...p.entries()].map((e) => e.join("=")).join(";"), [...p.keys()].join(), [...p.values()].join(),
                            seen.join(), pairs.join(";"), Object.prototype.toString.call(p.keys())].join("|");
                        """));
    }
}
