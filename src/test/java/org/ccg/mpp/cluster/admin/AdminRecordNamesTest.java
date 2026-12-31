package org.ccg.mpp.cluster.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminRecordKey.Kind;
import org.junit.jupiter.api.Test;

public class AdminRecordNamesTest {
    @Test
    public void projectKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.project("shop")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.project("../peer_escape_marker")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.project("admin")));
        assertFalse(AdminRecordNames.accepts(new AdminRecordKey(Kind.PROJECT, "shop", "other")));
    }

    @Test
    public void collIdentifiers() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.collection("shop", "orders")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.collection("shop", "..")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.collection("cluster", "orders")));
    }

    @Test
    public void userKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.user("alice")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.user("al")));
    }

    @Test
    public void schemaKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.schema("shop", "orders")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.schema("shop", "a/b")));
    }

    @Test
    public void triggersKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.triggers("shop", "orders")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.triggers("admin_pages", "orders")));
    }

    @Test
    public void procedureKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.procedure("shop", "nightly")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.procedure("shop", "../../peer_escape_marker")));
    }

    @Test
    public void scheduleKeys() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.schedule("shop", "nightly")));
        assertFalse(AdminRecordNames.accepts(AdminRecordKey.schedule("shop", "a\\b")));
    }

    @Test
    public void rejectsAPipeInsideAName() {
        assertNull(AdminRecordNames.parse("collection|shop|orders|extra"));
        assertNull(AdminRecordNames.parse("procedure|shop|a|b"));
    }

    @Test
    public void rejectsAUserKeyWithAProjectSegment() {
        assertNull(AdminRecordNames.parse("user|shop|alice"));
        assertFalse(AdminRecordNames.accepts(new AdminRecordKey(Kind.USER, "shop", "alice")));
    }

    @Test
    public void acceptsTheScriptRunsCollection() {
        assertTrue(AdminRecordNames.accepts(AdminRecordKey.collection("shop", "script_runs")));
    }

    @Test
    public void rejectsAKeyThatDoesNotRoundTrip() {
        assertNull(AdminRecordNames.parse("PROJECT|shop|shop"));
        assertNull(AdminRecordNames.parse("unknown|shop|shop"));
        assertNull(AdminRecordNames.parse("project|shop"));
        assertNull(AdminRecordNames.parse(null));
    }

    @Test
    public void parsesACanonicalKey() {
        assertEquals(AdminRecordKey.collection("shop", "orders"), AdminRecordNames.parse("collection|shop|orders"));
        assertEquals(AdminRecordKey.user("alice"), AdminRecordNames.parse("user||alice"));
    }
}
