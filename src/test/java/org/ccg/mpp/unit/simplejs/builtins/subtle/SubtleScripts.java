package org.ccg.mpp.unit.simplejs.builtins.subtle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;

final class SubtleScripts {
    static final String HELPERS = """
            const hex = (b) => [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, '0')).join('');
            const unhex = (h) => new Uint8Array(h.match(/../g).map(x => parseInt(x, 16)));
            const b64u = (bytes) => btoa(String.fromCharCode(...bytes)).replace(/\\+/g, '-').replace(/\\//g, '_')
                .replace(/=/g, '');
            const fromB64u = (text) => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/')),
                c => c.charCodeAt(0));
            const te = new TextEncoder();
            const td = new TextDecoder();
            const s = crypto.subtle;
            const failure = async (f) => { try { await f(); return 'none'; } catch (e) { return e.name; } };
            """;

    private SubtleScripts() {
    }

    static String run(String body) {
        final var result = new SimpleJs().run(HELPERS + body, SimpleHostBindings.empty());
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    static void assertRun(String expected, String body) {
        assertEquals(expected, run(body), body);
    }
}
