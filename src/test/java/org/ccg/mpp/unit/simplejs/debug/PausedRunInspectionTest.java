package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.InspectionProbe.*;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.debug.ScopeView;
import org.ccg.mpp.simplejs.debug.StalePauseException;
import org.ccg.mpp.simplejs.debug.VariableView;
import org.junit.jupiter.api.Test;

public class PausedRunInspectionTest {
    private static final String NESTED = """
            const outer = 10;
            function make() {
                const captured = 5;
                return function inner(x) {
                    if (x > 0) {
                        const blockOnly = x + captured;
                        return blockOnly + outer;
                    }
                    return 0;
                };
            }
            return make()(1);
            """;

    @Test
    public void test_stack_frames_name_function_module_and_line() {
        final var probe = InspectionProbe.create();
        final var frames = new ArrayList<String>();
        final var controller = inspecting(probe,
                run -> run.stackTrace(0, 0)
                        .forEach(frame -> frames.add(frame.name() + "@" + frame.module() + ":" + frame.line())))
                .breakAt(MAIN, line(1, 7));

        final var result = DebugRuns.run(NESTED, controller);

        assertEquals(16d, DebugRuns.number(result));
        assertEquals("inner@" + MAIN + ":7", frames.getFirst());
        assertTrue(frames.getLast().endsWith(MAIN + ":12"), frames.toString());
        assertEquals(frames.size(), probe.pauses.getFirst().totalFrames());
    }

    @Test
    public void test_scopes_are_block_local_closure_and_module() {
        final var names = new ArrayList<String>();
        final var blockVariables = new ArrayList<VariableView>();
        final var closureNames = new ArrayList<String>();
        final var moduleNames = new ArrayList<String>();
        final var probe = InspectionProbe.create();
        final var controller = inspecting(probe, run -> {
            final var scopes = run.scopes(0);
            scopes.stream().map(ScopeView::name).forEach(names::add);
            blockVariables.addAll(scopeVariables(run, 0, "Block"));
            for (final var scope : scopes) {
                final var listed = names(run.variables(scope.variablesReference(), null, 0, 0));
                if (scope.name().equals("Closure")) {
                    closureNames.addAll(listed);
                }
                if (scope.name().equals("Module")) {
                    moduleNames.addAll(listed);
                }
            }
        }).breakAt(MAIN, line(1, 7));

        DebugRuns.run(NESTED, controller);

        assertEquals("Block", names.getFirst());
        assertEquals("Local", names.get(1));
        assertEquals("Module", names.getLast());
        assertEquals("6", variable(blockVariables, "blockOnly").value());
        assertTrue(closureNames.contains("captured"), closureNames.toString());
        assertTrue(moduleNames.containsAll(List.of("outer", "make")), moduleNames.toString());
    }

    @Test
    public void test_a_tdz_binding_shows_as_uninitialized() {
        final var locals = new ArrayList<VariableView>();
        final var source = """
                function f() {
                    const before = 1;
                    const later = 2;
                    return before + later;
                }
                return f();
                """;
        final var controller = inspecting(InspectionProbe.create(),
                run -> locals.addAll(scopeVariables(run, 0, "Local"))).breakAt(MAIN, line(1, 3));

        DebugRuns.run(source, controller);

        assertEquals("1", variable(locals, "before").value());
        assertEquals("<uninitialized>", variable(locals, "later").value());
    }

    @Test
    public void test_builtins_are_hidden_from_the_module_scope() {
        final var moduleNames = new ArrayList<String>();
        final var controller = inspecting(InspectionProbe.create(),
                run -> moduleNames.addAll(names(scopeVariables(run, 0, "Module")))).breakAt(MAIN, line(1, 2));

        DebugRuns.run("var mine = 1;\nreturn mine;", controller);

        assertTrue(moduleNames.contains("mine"), moduleNames.toString());
        assertFalse(moduleNames.contains("Math"));
        assertFalse(moduleNames.contains("console"));
        assertFalse(moduleNames.contains("JSON"));
    }

    @Test
    public void test_this_is_listed_in_local() {
        final var locals = new ArrayList<VariableView>();
        final var source = """
                const counter = {
                    count: 3,
                    read() {
                        return this.count;
                    }
                };
                return counter.read();
                """;
        final var controller = inspecting(InspectionProbe.create(),
                run -> locals.addAll(scopeVariables(run, 0, "Local"))).breakAt(MAIN, line(1, 4));

        DebugRuns.run(source, controller);

        final var self = variable(locals, "this");
        assertEquals("Object", self.value());
        assertTrue(self.variablesReference() > 0);
    }

    @Test
    public void test_a_large_array_pages_through_indexed_variables() {
        final var page = new ArrayList<VariableView>();
        final var unfiltered = new ArrayList<VariableView>();
        final var bigView = new ArrayList<VariableView>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            final var big = variable(scopeVariables(run, 0, "Module"), "big");
            bigView.add(big);
            page.addAll(run.variables(big.variablesReference(), "indexed", 1000, 100));
            unfiltered.addAll(run.variables(big.variablesReference(), null, 0, 0));
        }).breakAt(MAIN, line(1, 2));

        DebugRuns.run("const big = Array.from({ length: 1200 }, (_, i) => i);\nreturn big.length;", controller);

        assertEquals("Array(1200)", bigView.getFirst().value());
        assertEquals(1200, bigView.getFirst().indexedVariables());
        assertEquals(100, page.size());
        assertEquals("1000", page.getFirst().name());
        assertEquals("1000", page.getFirst().value());
        assertEquals(500, unfiltered.size());
        assertEquals("length", unfiltered.getFirst().name());
    }

    @Test
    public void test_map_and_set_list_their_entries() {
        final var mapChildren = new ArrayList<VariableView>();
        final var entryChildren = new ArrayList<VariableView>();
        final var setChildren = new ArrayList<VariableView>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            final var module = scopeVariables(run, 0, "Module");
            mapChildren.addAll(run.variables(variable(module, "m").variablesReference(), null, 0, 0));
            final var entry = variable(mapChildren, "0");
            entryChildren.addAll(run.variables(entry.variablesReference(), null, 0, 0));
            setChildren.addAll(run.variables(variable(module, "s").variablesReference(), "indexed", 0, 10));
        }).breakAt(MAIN, line(1, 3));
        final var source = """
                const m = new Map([["a", 1], ["b", 2]]);
                const s = new Set(["x", "y"]);
                return m.size + s.size;
                """;

        DebugRuns.run(source, controller);

        assertEquals("2", variable(mapChildren, "size").value());
        assertEquals("\"a\" => 1", variable(mapChildren, "0").value());
        assertEquals(List.of("key", "value"), names(entryChildren));
        assertEquals(List.of("\"x\"", "\"y\""), setChildren.stream().map(VariableView::value).toList());
    }

    @Test
    public void test_a_getter_is_never_invoked() {
        final var children = new ArrayList<VariableView>();
        final var calls = new ArrayList<String>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            final var object = variable(scopeVariables(run, 0, "Module"), "o");
            children.addAll(run.variables(object.variablesReference(), null, 0, 0));
            calls.add(run.evaluate(0, "calls").value());
        }).breakAt(MAIN, line(1, 3));
        final var source = """
                let calls = 0;
                const o = { plain: 1, get g() { calls++; return 1; } };
                return calls;
                """;

        final var result = DebugRuns.run(source, controller);

        assertEquals(0d, DebugRuns.number(result));
        assertEquals("get", variable(children, "g").value());
        assertEquals("accessor", variable(children, "g").type());
        assertEquals(List.of("0"), calls);
    }

    @Test
    public void test_a_proxy_trap_is_never_invoked() {
        final var children = new ArrayList<VariableView>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            final var proxy = variable(scopeVariables(run, 0, "Module"), "p");
            children.addAll(run.variables(proxy.variablesReference(), null, 0, 0));
        }).breakAt(MAIN, line(1, 3));
        final var source = """
                let calls = 0;
                const p = new Proxy({}, { get() { calls++; return 1; }, ownKeys() { calls++; return []; } });
                return calls;
                """;

        final var result = DebugRuns.run(source, controller);

        assertEquals(0d, DebugRuns.number(result));
        assertEquals(List.of("[[Target]]", "[[Handler]]"), names(children));
    }

    @Test
    public void test_an_expression_bodied_arrow_frame_shows_its_own_parameters() {
        final var callerLocals = new ArrayList<VariableView>();
        final var controller = inspecting(InspectionProbe.create(),
                run -> callerLocals.addAll(scopeVariables(run, 1, "Local"))).breakAt(MAIN, line(1, 3));
        final var source = """
                const apply = (f, seed) => f(seed);
                function work(n) {
                    return n + 1;
                }
                return apply(work, 4);
                """;

        final var result = DebugRuns.run(source, controller);

        assertEquals(5d, DebugRuns.number(result));
        assertEquals("4", variable(callerLocals, "seed").value());
    }

    @Test
    public void test_handles_are_invalid_after_resume() {
        final var probe = InspectionProbe.create();
        final var controller = inspecting(probe, _ -> {
        }).breakAt(MAIN, line(1, 2));

        DebugRuns.run("const a = 1;\nreturn a;", controller);

        final var pause = probe.pauses.getFirst();
        assertThrows(StalePauseException.class, () -> pause.stackTrace(0, 1));
        assertThrows(StalePauseException.class, () -> pause.variables(1, null, 0, 0));
        assertThrows(StalePauseException.class, () -> pause.scopes(0));
    }

    @Test
    public void test_an_unknown_frame_or_reference_is_refused() {
        final var failures = new ArrayList<String>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            failures.add(assertThrows(StalePauseException.class, () -> run.scopes(9)).getMessage());
            failures.add(assertThrows(StalePauseException.class, () -> run.variables(99, null, 0, 0)).getMessage());
        }).breakAt(MAIN, line(1, 2));

        DebugRuns.run("const a = 1;\nreturn a;", controller);

        assertEquals(2, failures.size());
    }
}
