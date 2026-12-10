package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeValueTypesEqualityTest {
    private static final String COMPARE = """
            import util from "util";
            import assert from "node:assert/strict";
            const passes = (f) => {
                try {
                    f();
                    return true;
                } catch {
                    return false;
                }
            };
            const compare = (a, b) => [util.isDeepStrictEqual(a, b), passes(() => assert.deepEqual(a, b)),
                passes(() => assert.deepEqual({ nested: [a] }, { nested: [b] }))];
            """;

    @Test
    public void test_geo_values_compare_by_value() {
        assertRun("[[false,false,false],[true,true,true],[true,true,true]]", COMPARE + """
                return JSON.stringify([compare(new Geo(1, 2), new Geo(3, 4)), compare(new Geo(1, 2), new Geo(1, 2)),
                    compare(Geo.from("#geo(1,2)"), new Geo(1, 2))]);
                """);
    }

    @Test
    public void test_vector_values_compare_by_value() {
        assertRun("[[false,false,false],[true,true,true]]", COMPARE + """
                return JSON.stringify([compare(new Vector([1, 2]), new Vector([1, 3])),
                    compare(new Vector([1, 2]), new Vector([1, 2]))]);
                """);
    }

    @Test
    public void test_date_time_values_compare_by_value() {
        assertRun("[[false,false,false],[true,true,true],[false,false,false],[true,true,true]]", COMPARE + """
                return JSON.stringify([compare(new DbDateTime(2024, 1, 1), new DbDateTime(2024, 1, 2)),
                    compare(new DbDateTime(2024, 1, 1), new DbDateTime(2024, 1, 1)),
                    compare(new DbTime(9, 30), new DbTime(9, 31)), compare(new DbTime(9, 30), new DbTime(9, 30))]);
                """);
    }

    @Test
    public void test_different_value_types_are_unequal() {
        assertRun("[[false,false,false],[false,false,false]]", COMPARE + """
                return JSON.stringify([compare(new Geo(1, 2), { lat: 1, lng: 2 }),
                    compare(new DbTime(9, 30), new DbDateTime(2024, 1, 1))]);
                """);
    }

    @Test
    public void test_inspect_and_diff_show_the_value() {
        assertRun("[\"[Geo: #geo(1.0,2.0)]\",\"Expected values to be strictly deep-equal:\\n+ actual - expected\\n\\n"
                + "+ [Geo: #geo(1.0,2.0)]\\n- [Geo: #geo(3.0,4.0)]\\n\"]", COMPARE + """
                        let message;
                        try {
                            assert.deepEqual(new Geo(1, 2), new Geo(3, 4));
                        } catch (error) {
                            message = error.message;
                        }
                        return JSON.stringify([util.inspect(new Geo(1, 2)), message]);
                        """);
    }
}
