package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.InspectionProbe.inspecting;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.debug.VariableView;
import org.junit.jupiter.api.Test;

public class ValuePreviewTest {
    private static Map<String, VariableView> evaluateAll(List<String> expressions) {
        final var views = new LinkedHashMap<String, VariableView>();
        final var controller = inspecting(InspectionProbe.create(),
                run -> expressions.forEach(expression -> views.put(expression, run.evaluate(0, expression))))
                .breakAt(MAIN, line(1, 1));
        DebugRuns.run("const anchor = 1;\nreturn anchor;", controller);
        return views;
    }

    @Test
    public void test_long_strings_are_cut_at_the_preview_limit() {
        final var view = evaluateAll(List.of("'x'.repeat(5000)")).get("'x'.repeat(5000)");

        assertTrue(view.value().length() <= DebugLimits.PREVIEW_MAX_CHARS + 2, Integer.toString(view.value().length()));
        assertTrue(view.value().startsWith("\"xxx"));
        assertEquals("string", view.type());
    }

    @Test
    public void test_strings_escape_quotes_and_newlines() {
        assertEquals("\"a\\\"b\\nc\"", evaluateAll(List.of("'a\"b\\nc'")).get("'a\"b\\nc'").value());
    }

    @Test
    public void test_numbers_use_the_shared_formatter() {
        final var views = evaluateAll(List.of("0.1 + 0.2", "1e21", "-0", "NaN"));

        assertEquals("0.30000000000000004", views.get("0.1 + 0.2").value());
        assertEquals("1e+21", views.get("1e21").value());
        assertEquals("number", views.get("NaN").type());
    }

    @Test
    public void test_bigint_symbol_function_and_custom_types_render() {
        final var views = evaluateAll(List.of("10n", "Symbol('s')", "(function named() {})", "class K {}",
                "new Geo(1, 2)", "null", "undefined", "true", "new Error('bad')", "Promise.resolve(1)",
                "new Uint8Array(3)", "new WeakMap()", "new (class Point { constructor() { this.x = 1; } })()", "[1, 2]",
                "Math.max", "new Proxy({}, {})", "(function* () {})()", "new ArrayBuffer(2)", "new Number(3)"));

        assertEquals("10n", views.get("10n").value());
        assertEquals("Symbol(s)", views.get("Symbol('s')").value());
        assertEquals("ƒ named()", views.get("(function named() {})").value());
        assertTrue(views.get("new Geo(1, 2)").value().startsWith("#geo("), views.get("new Geo(1, 2)").value());
        assertEquals("null", views.get("null").type());
        assertEquals("undefined", views.get("undefined").value());
        assertEquals("true", views.get("true").value());
        assertEquals("Error: bad", views.get("new Error('bad')").value());
        assertEquals("Promise {<fulfilled>}", views.get("Promise.resolve(1)").value());
        assertEquals("Uint8Array(3)", views.get("new Uint8Array(3)").value());
        assertEquals("WeakMap(0)", views.get("new WeakMap()").value());
        assertEquals("Point", views.get("new (class Point { constructor() { this.x = 1; } })()").value());
        assertEquals("Array(2)", views.get("[1, 2]").value());
        assertTrue(views.get("Math.max").value().startsWith("ƒ max()"));
        assertEquals("Proxy", views.get("new Proxy({}, {})").value());
        assertEquals("Generator", views.get("(function* () {})()").value());
        assertEquals("ArrayBuffer", views.get("new ArrayBuffer(2)").value());
        assertTrue(views.get("new Number(3)").value().contains("3"));
        assertTrue(views.get("[1, 2]").variablesReference() > 0);
        assertEquals(0, views.get("10n").variablesReference());
    }
}
