package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ModuleResolver;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResolvedModule;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class MainModuleScopeTest {
    private static final String PREFIX = "procedures/";

    private record Bindings(Map<String, String> procedures) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public Consumer<String> console() {
            return null;
        }

        @Override
        public ResourceLimits limits() {
            return ResourceLimits.unlimited();
        }

        @Override
        public ModuleResolver moduleResolver() {
            return (specifier, _) -> {
                final var source = specifier.startsWith(PREFIX)
                        ? procedures.get(specifier.substring(PREFIX.length()))
                        : null;
                return source == null ? null : new ResolvedModule("procedure:" + specifier, source, null, specifier);
            };
        }
    }

    private static ScriptResult run(String source, Map<String, String> procedures) {
        final var result = new SimpleJs().run(source, new Bindings(procedures));
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result;
    }

    private static String text(String source) {
        return run(source, Map.of()).getValue().asJsonString().getValue();
    }

    @Test
    public void test_importing_node_crypto_leaves_the_web_crypto_global_alone() {
        assertEquals("object|undefined|function",
                text("import crypto from 'crypto';"
                        + " return [typeof globalThis.crypto.subtle, typeof globalThis.crypto.createHash,"
                        + " typeof crypto.createHash].join('|');"));
    }

    @Test
    public void test_an_imported_procedure_still_sees_the_global_the_main_module_shadowed() {
        final var result = run(
                "import crypto from 'node:crypto'; import { kind } from 'procedures/lib';"
                        + " return kind() + '|' + typeof crypto.createHash;",
                Map.of("lib", "export const kind = () => typeof crypto.hmac + ':' + typeof crypto.createHash;"));
        assertEquals("function:undefined|function", result.getValue().asJsonString().getValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"import EventEmitter from 'events'; return 'EventEmitter' in globalThis;",
            "import * as path from 'path'; return 'path' in globalThis;",
            "import { format } from 'util'; return 'format' in globalThis;",
            "import args from 'args'; var counter = 1; function helper() {} return 'counter' in globalThis"
                    + " || 'helper' in globalThis;",
            "export const shared = 1; return 'shared' in globalThis;"})
    public void test_nothing_a_module_declares_at_its_top_level_becomes_a_global(String source) {
        assertFalse(run(source, Map.of()).getValue().asJsonBoolean().getValue());
    }

    @Test
    public void test_a_module_top_level_var_is_not_visible_to_the_procedures_it_imports() {
        final var result = run("import { peek } from 'procedures/lib'; var secret = 'main'; return peek();",
                Map.of("lib", "export const peek = () => typeof secret;"));
        assertEquals("undefined", result.getValue().asJsonString().getValue());
    }

    @Test
    public void test_an_import_binding_is_immutable() {
        assertEquals("TypeError", text(
                "import args from 'args';" + " try { args = 1; return 'assigned'; } catch (e) { return e.name; }"));
    }

    @Test
    public void test_a_script_without_imports_or_exports_keeps_its_top_level_var_global() {
        assertTrue(run("var kept = 1; function helper() {} return 'kept' in globalThis && 'helper' in globalThis;",
                Map.of()).getValue().asJsonBoolean().getValue());
    }

    @Test
    public void test_this_is_undefined_at_the_top_level_of_a_module_and_in_its_arrows() {
        assertEquals("undefined|undefined", text(
                "import args from 'args'; const arrow = () => typeof this;" + " return typeof this + '|' + arrow();"));
    }

    @Test
    public void test_this_is_undefined_at_the_top_level_of_an_imported_procedure() {
        final var result = run("import { seen } from 'procedures/lib'; return seen;",
                Map.of("lib", "export const seen = typeof this;"));
        assertEquals("undefined", result.getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_classic_script_keeps_this_as_the_global_object() {
        assertTrue(run("return this === globalThis;", Map.of()).getValue().asJsonBoolean().getValue());
    }

    @Test
    public void test_a_method_called_from_a_module_still_gets_its_receiver() {
        assertEquals("box", text("import args from 'args'; const box = { name: 'box', who() { return this.name; } };"
                + " return box.who();"));
    }

    @Test
    public void test_a_module_still_awaits_and_returns_at_its_top_level() {
        assertEquals("3",
                text("import args from 'args'; const value = await Promise.resolve(3);" + " return String(value);"));
    }
}
