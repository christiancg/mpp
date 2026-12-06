package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;

final class NodeScripts {
    private NodeScripts() {
    }

    static String run(String script) {
        final var result = new SimpleJs().run(script, SimpleHostBindings.empty());
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    static void assertRun(String expected, String script) {
        assertEquals(expected, run(script), script);
    }
}
