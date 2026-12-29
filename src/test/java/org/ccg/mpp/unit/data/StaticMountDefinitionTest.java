package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.junit.jupiter.api.Test;

public class StaticMountDefinitionTest {
    private static StaticMountDefinition mount(String indexFile) {
        return new StaticMountDefinition("site",
                new StaticMountDefinition.Serving("/", "/public", indexFile, "index.html", "max-age=60", true), true,
                "admin", "storefront", 3, 10, 20, "admin");
    }

    @Test
    public void test_json_round_trip() {
        final var original = mount("index.html");
        final var copy = StaticMountDefinition.fromJsonObject(original.toJsonObject());
        assertEquals(original, copy);
        assertEquals(original.hashCode(), copy.hashCode());
        assertEquals("/", copy.getPathPrefix());
        assertEquals("admin", copy.getDefiner());
        assertEquals("storefront", copy.getDescription());
        assertTrue(copy.toString().contains("pathPrefix=/"));
    }

    @Test
    public void test_a_disabled_index_survives_the_round_trip() {
        final var copy = StaticMountDefinition.fromJsonObject(mount(null).toJsonObject());
        assertNull(copy.getServing().indexFile());
        assertNotEquals(mount("index.html"), copy);
    }

    @Test
    public void test_missing_fields_take_their_defaults() {
        final var json = new JsonObject();
        json.add("name", new JsonString("bare"));
        json.add("pathPrefix", new JsonString("/docs"));
        json.add("directory", new JsonString("/docs"));
        final var bare = StaticMountDefinition.fromJsonObject(json);
        assertEquals(StaticMountDefinition.DEFAULT_INDEX_FILE, bare.getServing().indexFile());
        assertEquals(StaticMountDefinition.DEFAULT_CACHE_CONTROL, bare.getServing().cacheControl());
        assertFalse(bare.getServing().serveHidden());
        assertNull(bare.getServing().fallbackFile());
        assertTrue(bare.isEnabled());
    }

    @Test
    public void test_disabled_copy() {
        final var disabled = mount("index.html").disabledCopy("definer lost READ", 99);
        assertFalse(disabled.isEnabled());
        assertEquals(4, disabled.getVersion());
        assertEquals("definer lost READ", disabled.getDisabledReason());
    }
}
