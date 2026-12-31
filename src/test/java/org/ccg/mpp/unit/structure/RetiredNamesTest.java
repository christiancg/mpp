package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

public class RetiredNamesTest {
    private static final Path RETIRED = Path.of("config/retired-names.txt");
    private static final String SELF = "src/test/java/org/ccg/mpp/unit/structure/RetiredNamesTest.java";

    static Map<String, String> retired() throws IOException {
        final var names = new TreeMap<String, String>();
        for (final var line : Files.readAllLines(RETIRED)) {
            if (!line.isBlank()) {
                final var separator = line.indexOf(' ');
                names.put(line.substring(0, separator), line.substring(separator + 1).trim());
            }
        }
        return names;
    }

    static List<String> uses(String file, String text, Pattern pattern, Map<String, String> retired) {
        final var uses = new ArrayList<String>();
        final var lines = text.split("\n", -1);
        for (var i = 0; i < lines.length; i++) {
            final var matcher = pattern.matcher(lines[i]);
            while (matcher.find()) {
                uses.add(file + ":" + (i + 1) + " says " + matcher.group() + ", now " + retired.get(matcher.group()));
            }
        }
        return uses;
    }

    static Pattern anyOf(Map<String, String> retired) {
        final var names = String.join("|", retired.keySet());
        return Pattern.compile("(?<![A-Za-z0-9_])(" + names + ")(?![A-Za-z0-9_])");
    }

    @Test
    public void test_no_retired_name_comes_back() throws Exception {
        final var retired = retired();
        final var pattern = anyOf(retired);
        final var uses = new ArrayList<String>();
        for (final var file : ScannedFiles.all()) {
            final var name = ScannedFiles.relative(file);
            if (!name.equals(SELF) && !name.equals(ScannedFiles.relative(RETIRED))) {
                uses.addAll(uses(name, Files.readString(file, StandardCharsets.ISO_8859_1), pattern, retired));
            }
        }
        assertTrue(uses.isEmpty(), RETIRED + " lists names that were replaced:\n" + String.join("\n", uses));
    }

    @Test
    public void test_a_replacement_is_not_itself_retired() throws Exception {
        final var retired = retired();
        assertFalse(retired.isEmpty());
        assertEquals(List.of(), retired.values().stream().filter(retired::containsKey).toList());
    }

    @Test
    public void test_only_a_whole_name_counts() {
        final var retired = Map.of("asField", "resultField");
        final var pattern = anyOf(retired);
        assertEquals(List.of("a.md:2 says asField, now resultField"),
                uses("a.md", "fine\n{\"asField\":1}", pattern, retired));
        assertEquals(List.of(), uses("a.md", "wasField asFields as_Field", pattern, retired));
    }
}
