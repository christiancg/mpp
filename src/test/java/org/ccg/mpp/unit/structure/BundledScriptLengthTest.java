package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class BundledScriptLengthTest {
    private static final Path BUNDLED_SCRIPTS = Path.of("src/main/resources/simplejs");
    private static final int MAX_LINES = 500;

    @Test
    public void test_no_bundled_script_passes_the_file_length_limit() throws IOException {
        assertFalse(scriptsUnder(BUNDLED_SCRIPTS).isEmpty(), "no bundled script found under " + BUNDLED_SCRIPTS);
        assertEquals(Map.of(), longerThanLimit(BUNDLED_SCRIPTS),
                "A bundled module is concatenated from files of at most " + MAX_LINES
                        + " lines: split the file and list the new one in BundledModules");
    }

    @Test
    public void test_a_script_one_line_over_the_limit_is_caught_and_other_files_are_ignored(@TempDir Path root)
            throws IOException {
        Files.createDirectories(root.resolve("node"));
        write(root.resolve("node/at-limit.js"), MAX_LINES);
        write(root.resolve("node/over-limit.js"), MAX_LINES + 1);
        write(root.resolve("intl-table.txt"), MAX_LINES * 3);

        assertEquals(Map.of("node/over-limit.js", MAX_LINES + 1), longerThanLimit(root));
    }

    private static Map<String, Integer> longerThanLimit(Path root) throws IOException {
        final var offenders = new TreeMap<String, Integer>();
        for (final var script : scriptsUnder(root)) {
            final var lines = Files.readAllLines(script, StandardCharsets.UTF_8).size();
            if (lines > MAX_LINES) {
                offenders.put(root.relativize(script).toString().replace('\\', '/'), lines);
            }
        }
        return offenders;
    }

    private static List<Path> scriptsUnder(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> path.toString().endsWith(".js") && Files.isRegularFile(path)).sorted().toList();
        }
    }

    private static void write(Path file, int lines) throws IOException {
        Files.writeString(file, "x;\n".repeat(lines), StandardCharsets.UTF_8);
    }
}
