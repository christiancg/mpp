package io.github.christiancg.mpp.client.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

public class UpdateTest {
    @Test
    public void test_every_call_returns_a_new_update_and_branches_stay_independent() {
        final var base = Update.create().set("a", 1);
        final var more = base.set("b", 2);
        final var less = base.unset("c");
        assertTrue(Update.create().isEmpty());
        assertEquals(List.of(new ValueAssignment("a", 1)), base.assignments());
        assertTrue(base.removals().isEmpty());
        assertEquals(2, more.assignments().size());
        assertEquals(1, less.assignments().size());
        assertEquals(List.of("c"), less.removals());
        assertThrows(UnsupportedOperationException.class, () -> base.assignments().clear());
        assertThrows(UnsupportedOperationException.class, () -> less.removals().clear());
    }

    @Test
    public void test_every_method_adds_its_change_in_order() {
        final var update = Update.create().set("status", "sold").copy("old", "price")
                .set("stock", MidOps.subtract("stock", 1)).increment("views", 2).unset("x", "y.z").unset("w");
        assertEquals(List.of(new ValueAssignment("status", "sold"), new CopyAssignment("old", "price"),
                new ComputedAssignment("stock", MidOps.subtract("stock", 1)),
                new ComputedAssignment("views", MidOps.sum("views", 2))), update.assignments());
        assertEquals(List.of("status", "old", "stock", "views"),
                update.assignments().stream().map(FieldAssignment::field).toList());
        assertEquals(List.of("x", "y.z", "w"), update.removals());
        assertFalse(update.isEmpty());
        assertFalse(Update.create().unset("x").isEmpty());
        assertTrue(Update.create().unset().isEmpty());
    }

    @Test
    public void test_a_null_is_a_value_and_an_operation_typed_as_object_is_still_computed() {
        assertEquals(List.of(new ValueAssignment("note", null)), Update.create().set("note", null).assignments());
        final Object operation = MidOps.abs("delta");
        assertEquals(List.of(new ComputedAssignment("d", MidOps.abs("delta"))),
                Update.create().set("d", operation).assignments());
    }
}
