package org.ccg.mpp.unit.data.admin;

import static org.ccg.mpp.test.EqualityChecks.assertDiffers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.junit.jupiter.api.Test;

public class AdminTransactionEntryTest {

    private JsonObject payload(String value) {
        final var obj = new JsonObject();
        obj.add("_id", new JsonString("doc-1"));
        obj.add("name", new JsonString(value));
        return obj;
    }

    @Test
    public void test_build_id_joins_transaction_and_seq() {
        assertEquals("txn-1" + Globals.COLL_IDENTIFIER_SEPARATOR + "3", AdminTransactionEntry.buildId("txn-1", 3));
    }

    @Test
    public void test_constructor_sets_fields_and_id() {
        final var entry = new AdminTransactionEntry("txn-1", "client-1", 2, AdminTransactionEntry.OP_TYPE_SAVE,
                "myProject", "myColl", payload("alice"));
        assertEquals(AdminTransactionEntry.buildId("txn-1", 2), entry.get_id());
        assertEquals("txn-1", entry.getTransactionId());
        assertEquals(2, entry.getSeq());
        assertEquals(AdminTransactionEntry.OP_TYPE_SAVE, entry.getOpType());
        assertEquals("myProject", entry.getTargetProject());
        assertEquals("myColl", entry.getTargetCollection());
        assertEquals("alice", entry.getPayload().get("name").asJsonString().getValue());
        assertEquals(Globals.ADMIN_PROJECT_NAME, entry.getProjectName());
        assertEquals(Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME, entry.getCollectionName());
    }

    @Test
    public void test_from_json_object_round_trip() {
        final var original = new AdminTransactionEntry("txn-2", "client-2", 5, AdminTransactionEntry.OP_TYPE_DELETE,
                "project2", "coll2", payload("bob"));
        // The persisted record carries its _id in the data (added when read back from the collection).
        original.getData().add(Globals.PK_FIELD, new JsonString(original.get_id()));
        final var restored = AdminTransactionEntry.fromJsonObject(original.getData());
        assertEquals(original.get_id(), restored.get_id());
        assertEquals(original.getTransactionId(), restored.getTransactionId());
        assertEquals(original.getSeq(), restored.getSeq());
        assertEquals(original.getOpType(), restored.getOpType());
        assertEquals(original.getTargetProject(), restored.getTargetProject());
        assertEquals(original.getTargetCollection(), restored.getTargetCollection());
        assertEquals(original, restored);
        assertEquals(original.hashCode(), restored.hashCode());
    }

    @Test
    public void test_equals_and_hashcode_distinguish_entries() {
        final var a = new AdminTransactionEntry("txn-3", "c", 1, AdminTransactionEntry.OP_TYPE_SAVE, "project", "coll",
                payload("x"));
        final var b = new AdminTransactionEntry("txn-3", "c", 2, AdminTransactionEntry.OP_TYPE_SAVE, "project", "coll",
                payload("x"));
        assertNotEquals(a, b);
        assertNotNull(a);
        assertDiffers(a, "not-an-entry");
    }

    @Test
    public void test_to_string_contains_key_fields() {
        final var entry = new AdminTransactionEntry("txn-4", "c", 0, AdminTransactionEntry.OP_TYPE_BULK_SAVE, "db",
                "coll", payload("y"));
        final var text = entry.toString();
        assertTrue(text.contains("txn-4"));
        assertTrue(text.contains(AdminTransactionEntry.OP_TYPE_BULK_SAVE));
    }

    @Test
    public void test_a_buffered_op_remembers_the_cascade_depth() {
        final var entry = new AdminTransactionEntry("tx", "client", 0, AdminTransactionEntry.OP_TYPE_SAVE, "project",
                "coll", new JsonObject());
        entry.setTriggerContext(List.of("id"), "someone", 3);
        final var data = entry.getData();
        data.addProperty(Globals.PK_FIELD, entry.get_id());

        final var roundTripped = AdminTransactionEntry.fromJsonObject(data);

        assertEquals(3, roundTripped.getTriggerDepth(),
                "a replay that reset the depth to zero ran triggers the online commit suppressed and restarted"
                        + " the cascade budget");
        assertEquals("someone", roundTripped.getActingUser());
    }

    @Test
    public void test_an_op_written_before_the_depth_field_reads_as_zero() {
        final var entry = new AdminTransactionEntry("tx", "client", 0, AdminTransactionEntry.OP_TYPE_SAVE, "project",
                "coll", new JsonObject());
        entry.setTriggerContext(List.of(), "someone", 0);
        final var data = entry.getData();
        data.addProperty(Globals.PK_FIELD, entry.get_id());
        data.remove("triggerDepth");

        assertEquals(0, AdminTransactionEntry.fromJsonObject(data).getTriggerDepth());
    }

    @Test
    public void test_a_stored_row_names_its_target_project_and_collection() {
        final var data = new AdminTransactionEntry("tx", "client", 1L, "SAVE", "myProject", "myColl", new JsonObject())
                .getData();
        assertEquals("myProject", data.get("targetProject").asJsonString().getValue());
        assertEquals("myColl", data.get("targetCollection").asJsonString().getValue());
    }
}
