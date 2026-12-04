package org.ccg.mpp.unit.simplejs.debug;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.debug.StopKind;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;
import org.ccg.mpp.simplejs.nodes.DebuggerStatement;
import org.junit.jupiter.api.Test;

public class DebuggerStatementTest {
    private static final String SOURCE = """
            const a = 1;
            debugger;
            return a;
            """;

    @Test
    public void test_parses_to_a_debugger_statement() {
        final var program = Parser.parse(Lexer.lexWithPositions("debugger;"));

        assertInstanceOf(DebuggerStatement.class, program.getBody().getFirst());
    }

    @Test
    public void test_pauses_only_with_a_controller() {
        final var controller = ScriptedController.continuing();

        final var result = DebugRuns.run(SOURCE, controller);

        assertEquals(1d, DebugRuns.number(result));
        assertEquals(List.of(2), controller.stoppedLines());
        assertEquals(StopKind.DEBUGGER, controller.stops.getFirst().reason().kind());
    }

    @Test
    public void test_is_a_no_op_without_one() {
        final var detached = DebugRuns.run(SOURCE, null);
        final var simpleJs = new SimpleJs();
        final var plain = simpleJs.run(simpleJs.compile(SOURCE, false), SimpleHostBindings.empty());

        assertEquals(1d, DebugRuns.number(detached));
        assertEquals(1d, DebugRuns.number(plain));
    }
}
