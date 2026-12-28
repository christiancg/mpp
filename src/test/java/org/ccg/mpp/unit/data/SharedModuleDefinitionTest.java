package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.data.SharedModuleDefinition.Audit;
import org.ccg.mpp.data.SharedModuleDefinition.Scope;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.junit.jupiter.api.Test;

public class SharedModuleDefinitionTest {
    private static final String SOURCE = "export const one = 1;";

    private static SharedModuleDefinition listed(String... projects) {
        return new SharedModuleDefinition("postgres", SOURCE, "driver", true, Scope.of(List.of(projects)),
                new Audit(3, 10, 20, "admin"));
    }

    private static SharedModuleDefinition everywhere() {
        return new SharedModuleDefinition("text", SOURCE, null, true, Scope.everyProject(),
                new Audit(1, 10, 10, "admin"));
    }

    @Test
    public void test_json_round_trip() {
        final var original = listed("shop", "billing");
        final var copy = SharedModuleDefinition.fromJsonObject(original.toJsonObject());
        assertEquals(original, copy);
        assertEquals(original.hashCode(), copy.hashCode());
        assertEquals("driver", copy.getDescription());
        assertEquals(SOURCE, copy.getSource());
        assertEquals(3, copy.getVersion());
        assertFalse(copy.isAllProjects());
        assertTrue(copy.toString().contains("projects=[billing, shop]"));
    }

    @Test
    public void test_projects_are_sorted_and_deduplicated() {
        assertEquals(List.of("billing", "shop"), listed("shop", "billing", "shop").getProjects());
    }

    @Test
    public void test_a_missing_projects_field_reads_as_none() {
        final var json = listed("shop").toJsonObject();
        json.remove("projects");
        json.remove("description");
        final var copy = SharedModuleDefinition.fromJsonObject(json);
        assertEquals(List.of(), copy.getProjects());
        assertNull(copy.getDescription());
        assertFalse(copy.isSharedWith("shop"));
    }

    @Test
    public void test_shared_with_a_listed_project_or_every_project() {
        final var module = listed("shop");
        assertTrue(module.isSharedWith("shop"));
        assertFalse(module.isSharedWith("billing"));
        assertTrue(module.listsProject("shop"));
        assertTrue(everywhere().isSharedWith("anything"));
        assertFalse(everywhere().listsProject("anything"));
    }

    @Test
    public void test_a_target_covers_an_importer_only_when_it_reaches_every_project_the_importer_does() {
        assertTrue(listed("shop", "billing").covers(listed("shop")));
        assertFalse(listed("shop").covers(listed("shop", "billing")));
        assertFalse(listed("shop").covers(everywhere()));
        assertTrue(everywhere().covers(everywhere()));
        assertTrue(everywhere().covers(listed("shop")));
    }

    @Test
    public void test_without_project_and_visible_to_return_copies() {
        final var module = listed("shop", "billing");
        assertEquals(List.of("billing"), module.withoutProject("shop").getProjects());
        assertEquals(List.of("shop"), module.visibleTo("shop"::equals).getProjects());
        assertEquals(List.of("billing", "shop"), module.getProjects());
        assertEquals(module.getVersion(), module.withoutProject("shop").getVersion());
    }

    @Test
    public void test_summary_drops_the_source_and_optionally_the_hash() {
        final var module = listed("shop");
        final JsonObject withHash = module.toSummaryJson(true);
        assertFalse(withHash.has("source"));
        assertTrue(withHash.has("sourceHash"));
        assertFalse(module.toSummaryJson(false).has("sourceHash"));
        assertTrue(module.toJsonObject().get("allProjects").isJsonBoolean());
    }

    @Test
    public void test_equality_covers_the_scope() {
        assertNotEquals(listed("shop"), listed("billing"));
        assertNotEquals(listed("shop"), everywhere());
        assertNotNull(listed("shop"));
        final var module = listed("shop");
        assertEquals(module, module);
    }
}
