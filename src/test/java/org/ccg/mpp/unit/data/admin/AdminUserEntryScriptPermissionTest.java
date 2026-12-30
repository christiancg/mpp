package org.ccg.mpp.unit.data.admin;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.junit.jupiter.api.Test;

public class AdminUserEntryScriptPermissionTest {
    private static AdminUserEntry entryWith(HashMap<String, ScriptPermissionLevel> scriptPermissions) {
        return new AdminUserEntry("user", "hash", false, new HashSet<>(), new HashMap<>(), new HashMap<>(),
                scriptPermissions);
    }

    private static JsonObject recordWithRawScriptPermissions(JsonObject rawScriptPermissions) {
        final var data = entryWith(new HashMap<>()).getData();
        data.add("scriptPermissions", rawScriptPermissions);
        return data;
    }

    @Test
    public void test_legacy_boolean_true_reads_as_run() {
        final var raw = new JsonObject();
        raw.add("myProject", JsonBoolean.of(true));
        final var parsed = AdminUserEntry.fromJsonObject(recordWithRawScriptPermissions(raw));
        assertEquals(ScriptPermissionLevel.RUN, parsed.getScriptPermissions().get("myProject"));
        assertTrue(parsed.canRunScripts("myProject"));
        assertFalse(parsed.canManageScripts("myProject"));
    }

    @Test
    public void test_legacy_boolean_false_reads_as_none() {
        final var raw = new JsonObject();
        raw.add("myProject", JsonBoolean.of(false));
        final var parsed = AdminUserEntry.fromJsonObject(recordWithRawScriptPermissions(raw));
        assertEquals(ScriptPermissionLevel.NONE, parsed.getScriptPermissions().get("myProject"));
        assertFalse(parsed.canRunScripts("myProject"));
    }

    @Test
    public void test_absent_project_reads_as_none() {
        final var entry = entryWith(new HashMap<>());
        assertFalse(entry.canRunScripts("myProject"));
        assertFalse(entry.canManageScripts("myProject"));
    }

    @Test
    public void test_level_string_round_trips() {
        final var grants = new HashMap<String, ScriptPermissionLevel>();
        grants.put("myProject", ScriptPermissionLevel.MANAGE);
        grants.put("otherdb", ScriptPermissionLevel.RUN);
        final var entry = entryWith(grants);
        final var parsed = AdminUserEntry.fromJsonObject(entry.getData());
        assertEquals(grants, parsed.getScriptPermissions());
        assertTrue(parsed.canManageScripts("myProject"));
        assertTrue(parsed.canRunScripts("otherdb"));
        assertFalse(parsed.canManageScripts("otherdb"));
    }

    @Test
    public void test_unrecognised_level_reads_as_none() {
        final var raw = new JsonObject();
        raw.add("myProject", new JsonString("MANAGER"));
        final var parsed = AdminUserEntry.fromJsonObject(recordWithRawScriptPermissions(raw));
        assertEquals(ScriptPermissionLevel.NONE, parsed.getScriptPermissions().get("myProject"));
        assertFalse(parsed.canRunScripts("myProject"));
    }

    // The mixed-version hazard, pinned: a record read from the legacy boolean form is persisted as the
    // string form on its next write, which a node without ScriptPermissionLevel cannot parse.
    @Test
    public void test_rebuild_data_writes_the_string_form() {
        final var raw = new JsonObject();
        raw.add("myProject", JsonBoolean.of(true));
        final var parsed = AdminUserEntry.fromJsonObject(recordWithRawScriptPermissions(raw));
        parsed.setAdmin(false);
        assertEquals("RUN",
                parsed.getData().get("scriptPermissions").asJsonObject().get("myProject").asJsonString().getValue());
    }

    @Test
    public void test_can_run_scripts_unchanged_for_legacy_records() {
        final var raw = new JsonObject();
        raw.add("granted", JsonBoolean.of(true));
        raw.add("revoked", JsonBoolean.of(false));
        final var parsed = AdminUserEntry.fromJsonObject(recordWithRawScriptPermissions(raw));
        assertTrue(parsed.canRunScripts("granted"));
        assertFalse(parsed.canRunScripts("revoked"));
        assertFalse(parsed.canRunScripts("unknown"));
    }

    @Test
    public void test_can_manage_scripts_requires_manage() {
        final var grants = new HashMap<String, ScriptPermissionLevel>();
        grants.put("none", ScriptPermissionLevel.NONE);
        grants.put("run", ScriptPermissionLevel.RUN);
        grants.put("manage", ScriptPermissionLevel.MANAGE);
        final var entry = entryWith(grants);
        assertFalse(entry.canManageScripts("none"));
        assertFalse(entry.canManageScripts("run"));
        assertTrue(entry.canManageScripts("manage"));
        assertTrue(entry.canRunScripts("manage"));
    }
}
