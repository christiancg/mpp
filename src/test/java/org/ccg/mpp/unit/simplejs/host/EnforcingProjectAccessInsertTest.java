package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class EnforcingProjectAccessInsertTest {
    private static final String INSERTER = "insertadmin";
    private static final String STRANGER = "insertstranger";
    private final EnforcingProjectAccess admin = new EnforcingProjectAccess(INSERTER, null);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        for (final var username : new String[]{INSERTER, STRANGER}) {
            final var request = new CreateUserRequest();
            request.setUsername(username);
            request.setPassword("password123");
            request.setAdmin(INSERTER.equals(username));
            request.setGlobalPermissions(new HashSet<>());
            request.setProjectPermissions(new HashMap<>());
            request.setCollectionPermissions(new HashMap<>());
            UserOperationHelper.processCreateUser(request);
        }
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static JsonObject named(String id, String name) {
        final var document = new JsonObject();
        document.add("_id", new JsonString(id));
        document.add("name", new JsonString(name));
        return document;
    }

    private String nameOf(String id) {
        final var document = admin.findById(TestGlobals.PROJECT, TestGlobals.COLL, id);
        assertNotNull(document, id);
        return document.get("name").asJsonString().getValue();
    }

    @Test
    public void test_an_insert_of_a_new_id_returns_the_stored_document() {
        final var stored = admin.insert(TestGlobals.PROJECT, TestGlobals.COLL, named("ins1", "first"));

        assertEquals("ins1", stored.get("_id").asJsonString().getValue());
        assertEquals("first", nameOf("ins1"));
    }

    @Test
    public void test_an_insert_of_an_existing_id_throws_and_changes_nothing() {
        admin.save(TestGlobals.PROJECT, TestGlobals.COLL, named("ins2", "first"));

        final var thrown = assertThrows(JsThrowException.class,
                () -> admin.insert(TestGlobals.PROJECT, TestGlobals.COLL, named("ins2", "second")));

        final var error = assertInstanceOf(JsObject.class, thrown.getValue());
        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getDefaultMessage(),
                ((JsString) error.get("message")).getValue());
        assertEquals("first", nameOf("ins2"));
    }

    @Test
    public void test_an_insert_without_a_grant_throws() {
        final var stranger = new EnforcingProjectAccess(STRANGER, null);

        assertThrows(JsThrowException.class,
                () -> stranger.insert(TestGlobals.PROJECT, TestGlobals.COLL, named("ins3", "x")));
    }

    @Test
    public void test_a_script_catches_a_refused_insert_and_carries_on() {
        admin.save(TestGlobals.PROJECT, TestGlobals.COLL, named("ins4", "first"));
        final var source = "import db from 'db'; let refused = false; try { db.insert('" + TestGlobals.PROJECT + "', '"
                + TestGlobals.COLL + "', {_id: 'ins4', name: 'second'}); } catch (e) { refused = true; } "
                + "db.insert('" + TestGlobals.PROJECT + "', '" + TestGlobals.COLL + "', {_id: 'ins5', name: 'after'}); "
                + "return refused;";

        final var result = new SimpleJs().run(source,
                new SimpleHostBindings(new JsonObject(), admin, null, ResourceLimits.unlimited()));

        assertFalse(result.isError());
        assertTrue(result.getValue().asJsonBoolean().getValue());
        assertEquals("first", nameOf("ins4"));
        assertEquals("after", nameOf("ins5"));
    }

    @Test
    public void test_a_bulk_insert_of_new_ids_lists_them_as_inserted() {
        final var outcome = admin.bulkInsert(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(named("bin1", "first"), named("bin2", "second")));

        assertEquals(List.of("bin1", "bin2"), outcome.insertedIds());
        assertTrue(outcome.updatedIds().isEmpty());
        assertEquals("second", nameOf("bin2"));
    }

    @Test
    public void test_a_script_catches_a_refused_bulk_insert_that_names_the_ids() {
        admin.save(TestGlobals.PROJECT, TestGlobals.COLL, named("bin3", "first"));
        final var source = "import db from 'db'; try { db.bulkInsert('" + TestGlobals.PROJECT + "', '"
                + TestGlobals.COLL + "', [{_id: 'bin4', name: 'new'}, {_id: 'bin3', name: 'second'}]); } "
                + "catch (e) { return e.message; }";

        final var result = new SimpleJs().run(source,
                new SimpleHostBindings(new JsonObject(), admin, null, ResourceLimits.unlimited()));

        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getDefaultMessage() + ": bin3",
                result.getValue().asJsonString().getValue());
        assertEquals("first", nameOf("bin3"));
        assertNull(admin.findById(TestGlobals.PROJECT, TestGlobals.COLL, "bin4"));
    }

    @Test
    public void test_a_bulk_insert_without_a_grant_throws() {
        final var stranger = new EnforcingProjectAccess(STRANGER, null);
        final var documents = List.of(named("bin5", "x"));

        assertThrows(JsThrowException.class,
                () -> stranger.bulkInsert(TestGlobals.PROJECT, TestGlobals.COLL, documents));
    }
}
