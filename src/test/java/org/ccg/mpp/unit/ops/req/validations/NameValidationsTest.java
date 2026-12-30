package org.ccg.mpp.unit.ops.req.validations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class NameValidationsTest {
    private static final String[] NAMES = {"abc", "a-b_c", "lib", "p".repeat(64), "p".repeat(65), "ab", "", " ", "..",
            ".", ".lib", "a/b", "a\\b", "lib\u0000", "lib\n", "café", "a b", "LIB_2"};
    private static final List<String> INPUTS = List.of("", "a", "ab", "abc", "a-b_c", "ABC123", "a".repeat(64),
            "a".repeat(65), "../x", "..", ".", "a/b", "a\\b", "a b", "a|b", "a.b", "ñandú", "abc\n", "abc\0", "_-_",
            "123", "x".repeat(63) + "!", "Zz9");

    @Test
    public void test_is_valid_procedure_name_agrees_with_the_wire_rule() {
        for (final var name : NAMES) {
            final var wire = RequestValidator.validate(new SaveProcedureRequest("myProject", name, "return 1;"))
                    .isValid();
            assertEquals(wire, NameValidations.isValidProcedureName(name), Arrays.toString(name.toCharArray()));
        }
    }

    @Test
    public void test_null_is_not_a_valid_procedure_name() {
        assertFalse(NameValidations.isValidProcedureName(null));
    }

    @Test
    public void test_a_resource_name_is_reported_as_a_resource_name() {
        final var saved = RequestValidator.validate(new SaveResourceRequest("myProject", "a/b", "CONFIG"));
        final var deleted = RequestValidator.validate(new DeleteResourceRequest("myProject", null));

        assertEquals("resource name must be 3-64 alphanumeric characters, underscores, or hyphens",
                saved.getErrorMessage());
        assertEquals("resource name is required", deleted.getErrorMessage());
        assertEquals("procedure name is required",
                RequestValidator.validate(new SaveProcedureRequest("myProject", null, "return 1;")).getErrorMessage());
    }

    private static String pattern(String name) throws Exception {
        return TestUtils.getPrivateStaticField(NameValidations.class, name, String.class);
    }

    @Test
    public void isNameAgreesWithTheNamePattern() throws Exception {
        final var regex = pattern("NAME_PATTERN");
        for (final var input : INPUTS) {
            assertEquals(input.matches(regex), NameValidations.isName(input), () -> "isName disagrees on " + input);
        }
        assertFalse(NameValidations.isName(null));
    }

    @Test
    public void isIdAgreesWithTheIdPattern() {
        final var regex = "^[a-zA-Z0-9_-]{1,64}$";
        for (final var input : INPUTS) {
            assertEquals(input.matches(regex), NameValidations.isId(input), () -> "isId disagrees on " + input);
        }
        assertFalse(NameValidations.isId(null));
    }

    @Test
    public void isUsernameAgreesWithTheUsernamePattern() throws Exception {
        final var regex = pattern("USERNAME_PATTERN");
        for (final var input : INPUTS) {
            assertEquals(input.matches(regex), NameValidations.isUsername(input),
                    () -> "isUsername disagrees on " + input);
        }
        assertFalse(NameValidations.isUsername(null));
    }

    @Test
    public void reservedProjectNamesFoldCase() {
        assertTrue(NameValidations.isReservedProjectName("admin"));
        assertTrue(NameValidations.isReservedProjectName("ADMIN"));
        assertTrue(NameValidations.isReservedProjectName("admin_pages"));
        assertTrue(NameValidations.isReservedProjectName("Cluster"));
        assertFalse(NameValidations.isReservedProjectName("administrator"));
    }
}
