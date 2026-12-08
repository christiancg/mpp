package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

public class PrivateFieldsTest {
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
    public void test_every_instance_field_is_private() {
        final var visible = nonPrivateFields(JavaSources.under(JavaSources.MAIN));
        assertTrue(visible.isEmpty(),
                "Instance fields are private (see code-conventions.md); add a getter/setter or a method that names"
                        + " the change:\n" + String.join("\n", visible));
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
