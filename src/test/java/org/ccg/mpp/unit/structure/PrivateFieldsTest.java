package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

public class PrivateFieldsTest {
    private static final Path BASELINE = Path.of("config/field-visibility-baseline.txt");

    static TreeSet<String> nonPrivateFields(List<JavaSources.JavaSourceFile> files) {
        final var fields = new TreeSet<String>();
        for (final var file : files) {
            for (final var name : FieldDeclarations.nonPrivateInstanceFields(file.text().code())) {
                fields.add(file.relativePath() + " " + name);
            }
        }
        return fields;
    }

    @Test
    public void test_no_new_instance_field_is_visible_outside_its_class_and_the_baseline_is_exact() throws Exception {
        final var current = nonPrivateFields(JavaSources.under(JavaSources.MAIN));
        if (!Files.exists(BASELINE)) {
            fail(BASELINE + " is missing; create it with exactly these lines:\n" + String.join("\n", current));
        }
        final var baseline = new TreeSet<String>();
        Files.readAllLines(BASELINE, StandardCharsets.UTF_8).stream().map(String::strip).filter(line -> !line.isEmpty())
                .forEach(baseline::add);
        final var problems = new ArrayList<String>();
        current.stream().filter(field -> !baseline.contains(field))
                .forEach(field -> problems.add("make it private and add a getter/setter: " + field));
        baseline.stream().filter(field -> !current.contains(field))
                .forEach(field -> problems.add("no longer exists, remove it from the baseline: " + field));
        assertTrue(problems.isEmpty(), "Instance fields are private (see code-conventions.md); " + BASELINE
                + " only goes down:\n" + String.join("\n", problems));
    }

    @Test
    public void test_the_scanner_finds_package_protected_and_public_instance_fields_only() {
        final var source = """
                @SuppressWarnings(value = "x")
                class Outer {
                    private int hidden;
                    static int shared;
                    private static final int CONSTANT = 1;
                    int visible;
                    protected final String inherited = "a";
                    public java.util.Map<String, Integer> exposed = new java.util.HashMap<>(), second;
                    int[] numbers = {1, 2};
                    Runnable task = () -> { int local = 1; };
                    @Deprecated(since = "1") int annotated;
                    Outer() { int local = 2; }
                    @SuppressWarnings(value = "y") void method() { int local = 3; }
                    abstract int abstractMethod(int x);
                    static final class Inner { boolean flag; private boolean secret; }
                    interface Api { int CONSTANT_TOO = 2; }
                    enum Kind { A(1), B(2) { void x() {} }; final int code; Kind(int c) { code = c; } }
                    record Point(int x) { static int count; }
                    Object anonymous = new Object() { int ignored; };
                    long last;
                }
                """;
        assertEquals(List.of("visible", "inherited", "exposed", "second", "numbers", "task", "annotated", "flag",
                "code", "anonymous", "last"), FieldDeclarations.nonPrivateInstanceFields(source));
    }
}
