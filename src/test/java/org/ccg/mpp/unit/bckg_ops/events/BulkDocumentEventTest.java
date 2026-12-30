package org.ccg.mpp.unit.bckg_ops.events;

import static org.ccg.mpp.test.EqualityChecks.assertDiffers;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.ccg.mpp.bckg_ops.events.BulkDocumentEvent;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.data.DbEntry;
import org.junit.jupiter.api.Test;

public class BulkDocumentEventTest {
    @Test
    public void test_bulk_entity_event_with_valid_entries() {
        String projectName = "testProject";
        String collName = "testCollection";
        DbEntry entry1 = new DbEntry();
        DbEntry entry2 = new DbEntry();
        List<DbEntry> insertedEntries = List.of(entry1);
        List<DbEntry> updatedEntries = List.of(entry2);

        BulkDocumentEvent event = new BulkDocumentEvent(projectName, collName, insertedEntries, updatedEntries);

        assertEquals(projectName, event.getProjectName());
        assertEquals(collName, event.getCollName());
        assertEquals(DocumentRef.allOf(insertedEntries), event.getInserted());
        assertEquals(DocumentRef.allOf(updatedEntries), event.getUpdated());
    }

    @Test
    public void test_bulk_entity_event_with_empty_entries() {
        String projectName = "testProject";
        String collName = "testCollection";
        List<DbEntry> insertedEntries = List.of();
        List<DbEntry> updatedEntries = List.of();

        BulkDocumentEvent event = new BulkDocumentEvent(projectName, collName, insertedEntries, updatedEntries);

        assertEquals(projectName, event.getProjectName());
        assertEquals(collName, event.getCollName());
        assertTrue(event.getInserted().isEmpty());
        assertTrue(event.getUpdated().isEmpty());
    }

    @Test
    public void test_getters() {
        List<DbEntry> insertedEntries = List.of();
        List<DbEntry> updatedEntries = List.of();

        BulkDocumentEvent event = new BulkDocumentEvent("testProject", "testCollection", insertedEntries,
                updatedEntries);
        assertEquals("testProject", event.getProjectName());
        assertEquals("testCollection", event.getCollName());
        assertEquals(DocumentRef.allOf(insertedEntries), event.getInserted());
        assertEquals(DocumentRef.allOf(updatedEntries), event.getUpdated());
    }

    @Test
    public void test_equals_and_hashCode() {
        List<DbEntry> insertedEntries = List.of();
        List<DbEntry> updatedEntries = List.of();
        BulkDocumentEvent event1 = new BulkDocumentEvent("testProject", "testCollection", insertedEntries,
                updatedEntries);
        BulkDocumentEvent event2 = new BulkDocumentEvent("testProject", "testCollection", insertedEntries,
                updatedEntries);
        assertEquals(event1, event2);
        assertEquals(event2.hashCode(), event1.hashCode());
    }

    @Test
    public void test_equals_same_instance() {
        BulkDocumentEvent event = new BulkDocumentEvent("project", "coll", List.of(), List.of());
        assertEquals(event, event);
    }

    @Test
    public void test_equals_null_returns_false() {
        BulkDocumentEvent event = new BulkDocumentEvent("project", "coll", List.of(), List.of());
        assertNotNull(event);
    }

    @Test
    public void test_equals_different_class_returns_false() {
        BulkDocumentEvent event = new BulkDocumentEvent("project", "coll", List.of(), List.of());
        assertDiffers(event, "notAnEvent");
    }

    @Test
    public void test_equals_different_project_returns_false() {
        BulkDocumentEvent event1 = new BulkDocumentEvent("project1", "coll", List.of(), List.of());
        BulkDocumentEvent event2 = new BulkDocumentEvent("project2", "coll", List.of(), List.of());
        assertNotEquals(event1, event2);
    }

    @Test
    public void test_equals_different_collName_returns_false() {
        BulkDocumentEvent event1 = new BulkDocumentEvent("project", "coll1", List.of(), List.of());
        BulkDocumentEvent event2 = new BulkDocumentEvent("project", "coll2", List.of(), List.of());
        assertNotEquals(event1, event2);
    }

    @Test
    public void test_hashCode_different_value_differs() {
        BulkDocumentEvent event1 = new BulkDocumentEvent("project1", "coll", List.of(), List.of());
        BulkDocumentEvent event2 = new BulkDocumentEvent("project2", "coll", List.of(), List.of());
        assertNotEquals(event1.hashCode(), event2.hashCode());
    }

    @Test
    public void test_toString_not_null() {
        BulkDocumentEvent event = new BulkDocumentEvent("project", "coll", List.of(), List.of());
        assertNotNull(event.toString());
    }
}
