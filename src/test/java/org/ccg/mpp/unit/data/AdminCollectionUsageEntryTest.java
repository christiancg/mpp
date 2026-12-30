package org.ccg.mpp.unit.data;

import static org.ccg.mpp.test.EqualityChecks.assertDiffers;
import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.cache.AccessKind;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminCollectionUsageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.junit.jupiter.api.Test;

public class AdminCollectionUsageEntryTest {

    @Test
    public void test_construct_with_all_fields() {
        final var entry = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "myProject", "myColl", "myField", 42L,
                1_000L);
        assertEquals(AccessKind.COLLECTION, entry.getKind());
        assertEquals("myProject", entry.getTargetProject());
        assertEquals("myColl", entry.getCollName());
        assertEquals("myField", entry.getIndexKey());
        assertEquals(42L, entry.getAccessCount());
        assertEquals(1_000L, entry.getLastAccessAt());
        assertEquals(Globals.ADMIN_PROJECT_NAME, entry.getProjectName());
        assertEquals(Globals.ADMIN_COLLECTION_USAGE_COLLECTION_NAME, entry.getCollectionName());
        assertEquals(AdminCollectionUsageEntry.buildId("myProject", "myColl", "myField"), entry.get_id());
    }

    @Test
    public void test_null_indexKey_becomes_empty() {
        final var entry = new AdminCollectionUsageEntry(AccessKind.PK_INDEX, "project", "coll", null, 1L, 1L);
        assertEquals("", entry.getIndexKey());
    }

    @Test
    public void test_buildId_format() {
        assertEquals(
                "project" + Globals.COLL_IDENTIFIER_SEPARATOR + "coll" + Globals.COLL_IDENTIFIER_SEPARATOR + "field",
                AdminCollectionUsageEntry.buildId("project", "coll", "field"));
        assertEquals("project" + Globals.COLL_IDENTIFIER_SEPARATOR + "coll" + Globals.COLL_IDENTIFIER_SEPARATOR,
                AdminCollectionUsageEntry.buildId("project", "coll", null));
    }

    @Test
    public void test_fromJsonObject_round_trip() {
        final var data = new JsonObject();
        final var id = AdminCollectionUsageEntry.buildId("project", "coll", "field");
        data.add(Globals.PK_FIELD, new JsonString(id));
        data.add("kind", new JsonString(AccessKind.FIELD_INDEX.name()));
        data.add("project", new JsonString("project"));
        data.add("collection", new JsonString("coll"));
        data.add("indexKey", new JsonString("field"));
        data.add("accessCount", new JsonString("7"));
        data.add("lastAccessAt", new JsonString("123"));
        final var entry = AdminCollectionUsageEntry.fromJsonObject(data);
        assertEquals(AccessKind.FIELD_INDEX, entry.getKind());
        assertEquals("project", entry.getTargetProject());
        assertEquals("coll", entry.getCollName());
        assertEquals("field", entry.getIndexKey());
        assertEquals(7L, entry.getAccessCount());
        assertEquals(123L, entry.getLastAccessAt());
        assertEquals(id, entry.get_id());
    }

    @Test
    public void test_setters_update_data() {
        final var entry = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        entry.setAccessCount(99L);
        entry.setLastAccessAt(500L);
        assertEquals(99L, entry.getAccessCount());
        assertEquals(500L, entry.getLastAccessAt());
        assertEquals("99", entry.getData().get("accessCount").asJsonString().getValue());
        assertEquals("500", entry.getData().get("lastAccessAt").asJsonString().getValue());
    }

    @Test
    public void test_equals_and_hashCode() {
        final var e1 = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        final var e2 = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        assertEquals(e1, e2);
        assertEquals(e1.hashCode(), e2.hashCode());
    }

    @Test
    public void test_equals_same_instance() {
        final var e = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        assertEquals(e, e);
    }

    @Test
    public void test_equals_null_and_different_class() {
        final var e = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        assertNotNull(e);
        assertDiffers(e, "string");
    }

    @Test
    public void test_equals_different_kind() {
        final var e1 = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        final var e2 = new AdminCollectionUsageEntry(AccessKind.PK_INDEX, "project", "coll", "", 1L, 2L);
        assertNotEquals(e1, e2);
    }

    @Test
    public void test_toString_not_null() {
        final var e = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L);
        assertNotNull(e.toString());
    }

    @Test
    public void test_a_stored_row_names_its_target_as_the_wire_does() {
        final var data = new AdminCollectionUsageEntry(AccessKind.COLLECTION, "project", "coll", "", 1L, 2L).getData();
        assertEquals("project", data.get("project").asJsonString().getValue());
        assertEquals("coll", data.get("collection").asJsonString().getValue());
    }
}
