package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;

final class WebScripts {
    private static final SimpleJs ENGINE = new SimpleJs();
    private static final ResourceLimits LIMITS = new ResourceLimits(-1, 10_000, -1, false, false, List.of(), -1, -1);

    private WebScripts() {
    }

    static ScriptResult run(String source) {
        return ENGINE.run(source, new SimpleHostBindings(new JsonObject(), null, null, LIMITS));
    }

    static String text(String source) {
        final var result = run(source);
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    static String error(String source) {
        final var result = run(source);
        assertTrue(result.isError(), () -> "expected an error, got " + result.getValue());
        return result.getErrorName() + ": " + result.getErrorMessage();
    }
}
