package io.github.christiancg.mpp.client.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class SharedModuleDefinitionTest {
    @Test
    public void test_a_definition_shared_with_projects_leaves_every_option_to_the_server() {
        final var module = SharedModuleDefinition.builder("postgres", "export const one = 1;")
                .sharedWith("shop", "billing").build();
        assertEquals("postgres", module.name());
        assertEquals("export const one = 1;", module.source());
        assertFalse(module.allProjects());
        assertEquals(List.of("shop", "billing"), module.projects());
        assertTrue(module.description().isEmpty());
        assertTrue(module.enabled().isEmpty());
        assertTrue(module.ifVersion().isEmpty());
    }

    @Test
    public void test_a_definition_shared_with_all_projects_exposes_what_was_set() {
        final var module = SharedModuleDefinition.builder("text", "export const one = 1;").sharedWithAllProjects()
                .description("helpers").enabled(false).ifVersion(0).build();
        assertTrue(module.allProjects());
        assertTrue(module.projects().isEmpty());
        assertEquals("helpers", module.description().orElseThrow());
        assertEquals(false, module.enabled().orElseThrow());
        assertEquals(OptionalLong.of(0), module.ifVersion());
    }

    @Test
    public void test_a_definition_needs_exactly_one_of_projects_and_all_projects() {
        assertThrows(IllegalArgumentException.class, () -> SharedModuleDefinition.builder("m", "x").build());
        assertThrows(IllegalArgumentException.class,
                () -> SharedModuleDefinition.builder("m", "x").sharedWith().build());
        assertThrows(IllegalArgumentException.class,
                () -> SharedModuleDefinition.builder("m", "x").sharedWith("shop").sharedWithAllProjects().build());
        assertThrows(NullPointerException.class, () -> SharedModuleDefinition.builder("m", "x").sharedWith("a", null));
    }
}
