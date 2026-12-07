package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.ccg.mpp.simplejs.host.HostModuleRegistry;
import org.junit.jupiter.api.Test;

public class ScriptModuleTypingsTest {
    private static final Path DECLARATIONS = Path.of("clients/vscode/media");
    private static final Pattern DECLARED_MODULE = Pattern.compile("^declare module \"([^\"]+)\"", Pattern.MULTILINE);

    private static Set<String> declaredModules() throws IOException {
        final var declared = new TreeSet<String>();
        try (Stream<Path> files = Files.list(DECLARATIONS)) {
            for (final var file : files.filter(path -> path.toString().endsWith(".d.ts")).toList()) {
                DECLARED_MODULE.matcher(Files.readString(file, StandardCharsets.UTF_8)).results()
                        .forEach(match -> declared.add(match.group(1)));
            }
        }
        return declared;
    }

    @Test
    public void test_every_module_a_script_can_import_has_type_declarations_for_the_editor() throws IOException {
        final var importable = new TreeSet<>(HostModuleRegistry.RESERVED);
        importable.addAll(HostModuleRegistry.builtIn().specifiers());
        final var missing = new TreeSet<>(importable);
        missing.removeAll(declaredModules());
        assertEquals(Set.of(), missing, "add a declare module for each to clients/vscode/media/*.d.ts");
    }

    @Test
    public void test_every_declared_module_is_one_a_script_can_import() throws IOException {
        final var declared = declaredModules();
        assertTrue(declared.size() > 1);
        final var importable = new TreeSet<>(HostModuleRegistry.RESERVED);
        importable.addAll(HostModuleRegistry.builtIn().specifiers());
        final var unknown = new TreeSet<>(declared);
        unknown.removeAll(importable);
        assertEquals(Set.of(), unknown);
    }
}
