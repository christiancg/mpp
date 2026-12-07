package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.builtins.net.NetModule;
import org.ccg.mpp.simplejs.builtins.zlib.ZlibModule;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.HostModule;
import org.ccg.mpp.simplejs.host.HostModuleContext;
import org.ccg.mpp.simplejs.host.HostModuleRegistry;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;
import org.junit.jupiter.api.Test;

public class HostModuleRegistryTest {
    private static HostModule module(String specifier) {
        return new HostModule() {
            @Override
            public String specifier() {
                return specifier;
            }

            @Override
            public JsValue create(HostModuleContext context) {
                final var exports = new JsObject();
                exports.set("greeting", new JsString("hello from " + specifier));
                return exports;
            }
        };
    }

    private record RegistryBindings(JsonObject args, ProjectAccess project, Consumer<String> console,
            ResourceLimits limits, HostModuleRegistry modules) implements HostBindings {
    }

    @Test
    public void test_the_built_in_registry_resolves_net() {
        assertInstanceOf(NetModule.class, HostModuleRegistry.builtIn().find("net"));
        assertNull(HostModuleRegistry.builtIn().find("node:net"));
        assertNull(HostModuleRegistry.builtIn().find(null));
    }

    @Test
    public void test_the_built_in_registry_resolves_zlib_by_both_names() {
        assertInstanceOf(ZlibModule.class, HostModuleRegistry.builtIn().find("zlib"));
        assertInstanceOf(ZlibModule.class, HostModuleRegistry.builtIn().find("node:zlib"));
    }

    @Test
    public void test_every_switch_specifier_is_reserved() {
        for (final var specifier : List.of("args", "db", "script", "fs", "node:fs", "fs/promises", "node:fs/promises",
                "buffer", "node:buffer", "path", "node:path", "path/posix", "node:path/posix", "middleware")) {
            final var builder = HostModuleRegistry.builder();
            assertThrows(IllegalArgumentException.class, () -> builder.register(module(specifier)), specifier);
        }
    }

    @Test
    public void test_procedure_specifiers_blank_and_duplicates_are_refused() {
        final var builder = HostModuleRegistry.builder().register(module("extra"));
        assertThrows(IllegalArgumentException.class, () -> builder.register(module("procedures/x")));
        assertThrows(IllegalArgumentException.class, () -> builder.register(module(" ")));
        assertThrows(IllegalArgumentException.class, () -> builder.register(module(null)));
        assertThrows(IllegalArgumentException.class, () -> builder.register(module("extra")));
    }

    @Test
    public void test_a_registered_module_is_imported_once_per_run() {
        final var registry = HostModuleRegistry.builder().register(module("extra")).build();
        final var bindings = new RegistryBindings(new JsonObject(), null, null, ResourceLimits.unlimited(), registry);
        final var result = new SimpleJs().run("""
                import extra from "extra";
                import * as again from "extra";
                return [extra.greeting, extra === again.default];
                """, bindings);
        final var values = result.getValue().asJsonArray();
        assertEquals("hello from extra", values.get(0).asJsonString().getValue());
        assertEquals(true, values.get(1).asJsonBoolean().getValue());
    }

    @Test
    public void test_an_unregistered_specifier_falls_through_to_the_resolver() {
        final var registry = HostModuleRegistry.builder().build();
        final var bindings = new RegistryBindings(new JsonObject(), null, null, ResourceLimits.unlimited(), registry);
        final var result = new SimpleJs().run("import net from \"net\"; return 1;", bindings);
        assertEquals("Cannot find module 'net'", result.getErrorMessage());
    }

    @Test
    public void test_the_default_bindings_use_the_built_in_registry() {
        final HostBindings bindings = new HostBindings() {
            @Override
            public JsonObject args() {
                return null;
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
                return null;
            }
        };
        assertSame(HostModuleRegistry.builtIn(), bindings.modules());
        assertNull(bindings.sockets());
    }
}
