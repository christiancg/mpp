package org.ccg.mpp.unit.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.utils.TextIndexName;
import org.junit.jupiter.api.Test;

public class TextIndexNameTest {
    @Test
    public void test_a_field_round_trips_through_its_text_name() {
        assertEquals("title~text", TextIndexName.of("title"));
        assertEquals("title", TextIndexName.fieldOf(TextIndexName.of("title")));
        assertEquals("a.b", TextIndexName.fieldOf(TextIndexName.of("a.b")));
    }

    @Test
    public void test_a_reply_shows_the_field_behind_a_text_name() {
        assertEquals("title", TextIndexName.displayName("title~text"));
        assertEquals("a,b", TextIndexName.displayName("a,b"));
        assertEquals(List.of("title", "title"), TextIndexName.displayNames(List.of("title", "title~text")));
    }

    @Test
    public void test_only_a_name_with_the_suffix_is_a_text_name() {
        assertTrue(TextIndexName.isText("title~text"));
        assertFalse(TextIndexName.isText("title"));
        assertFalse(TextIndexName.isText("tenantId,email"));
    }

    @Test
    public void test_names_in_picks_the_text_names_out() {
        assertEquals(Set.of("title~text"), TextIndexName.namesIn(List.of("title", "title~text", "a,b")));
        assertTrue(TextIndexName.namesIn(List.of("title")).isEmpty());
    }

    @Test
    public void test_a_registered_name_may_carry_the_text_suffix_on_one_valid_field() {
        assertTrue(NameValidations.isRegisteredIndexName("title~text"));
        assertTrue(NameValidations.isRegisteredIndexName("title"));
        assertTrue(NameValidations.isRegisteredIndexName("tenantId,email"));
        assertFalse(NameValidations.isRegisteredIndexName("~text"));
        assertFalse(NameValidations.isRegisteredIndexName("a,b~text"));
        assertFalse(NameValidations.isRegisteredIndexName("ti/tle~text"));
        assertFalse(NameValidations.isIndexName("title~text"));
    }
}
