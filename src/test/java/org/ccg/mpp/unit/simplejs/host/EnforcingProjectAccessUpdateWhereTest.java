package org.ccg.mpp.unit.simplejs.host;

import static org.ccg.mpp.test.FieldChangeRequests.document;
import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class EnforcingProjectAccessUpdateWhereTest {
    private static final String UPDATER = "updatewhereadmin";
    private static final String STRANGER = "updatewherestranger";
    private final EnforcingProjectAccess admin = new EnforcingProjectAccess(UPDATER, null);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        for (final var username : new String[]{UPDATER, STRANGER}) {
            final var request = new CreateUserRequest();
            request.setUsername(username);
            request.setPassword("password123");
            request.setAdmin(UPDATER.equals(username));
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

    private void seed(String id, String tag) {
        final var document = new JsonObject();
        document.add("_id", new JsonString(id));
        document.add("tag", new JsonString(tag));
        document.add("kept", new JsonString("k-" + id));
        admin.save(TestGlobals.PROJECT, TestGlobals.COLL, document);
    }

    private static JsonObject tagIs(String tag) {
        final var condition = new JsonObject();
        condition.add("fieldOperatorType", new JsonString("EQUALS"));
        condition.add("field", new JsonString("tag"));
        condition.add("value", new JsonString(tag));
        return condition;
    }

    private static JsonObject stateTo(String state) {
        final var patch = new JsonObject();
        patch.add("state", new JsonString(state));
        return patch;
    }

    private String field(String id, String name) {
        final var document = admin.findById(TestGlobals.PROJECT, TestGlobals.COLL, id);
        assertNotNull(document, id);
        return document.has(name) ? document.get(name).asJsonString().getValue() : null;
    }

    @Test
    public void test_update_where_merges_into_every_match_and_returns_the_count() {
        seed("uw1", "bump");
        seed("uw2", "bump");
        seed("uw3", "stay");

        assertEquals(2L, admin.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("bump"), stateTo("bumped")));

        assertEquals("bumped", field("uw1", "state"));
        assertEquals("k-uw1", field("uw1", "kept"));
        assertEquals("bumped", field("uw2", "state"));
        assertNull(field("uw3", "state"));
    }

    @Test
    public void test_update_where_of_nothing_returns_zero() {
        assertEquals(0L, admin.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("absent"), stateTo("x")));
    }

    @Test
    public void test_update_where_past_the_cap_throws_and_changes_nothing() throws Exception {
        final var configuration = Configuration.getInstance();
        seed("ucap1", "capped");
        seed("ucap2", "capped");
        TestUtils.setPrivateField(configuration, "updateMaxMatches", 1);
        try {
            assertThrows(JsThrowException.class,
                    () -> admin.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("capped"), stateTo("x")));
        } finally {
            TestUtils.setPrivateField(configuration, "updateMaxMatches", ConfigKey.UPDATE_MAX_MATCHES.defaultValue());
        }
        assertNull(field("ucap1", "state"));
    }

    @Test
    public void test_update_where_with_an_id_in_the_patch_throws() {
        final var patch = stateTo("x");
        patch.add("_id", new JsonString("renamed"));

        assertThrows(JsThrowException.class,
                () -> admin.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("bump"), patch));
    }

    @Test
    public void test_update_where_passes_a_schema_requiring_fields_the_patch_lacks() {
        final var processor = IocContainer.get(OperationProcessor.class);
        seed("ureq1", "required");
        assertEquals(OperationStatus.OK,
                processor.processMessage(RequestParser.parseRequest("{\"type\":\"SAVE_SCHEMA\",\"projectName\":\""
                        + TestGlobals.PROJECT + "\",\"collectionName\":\"" + TestGlobals.COLL
                        + "\",\"schema\":{\"type\":\"object\",\"required\":[\"tag\",\"kept\"]}}")).getStatus());
        try {
            assertEquals(1L,
                    admin.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("required"), stateTo("validated")));
        } finally {
            processor.processMessage(RequestParser.parseRequest("{\"type\":\"DELETE_SCHEMA\",\"projectName\":\""
                    + TestGlobals.PROJECT + "\",\"collectionName\":\"" + TestGlobals.COLL + "\"}"));
        }
        assertEquals("validated", field("ureq1", "state"));
    }

    @Test
    public void test_update_where_without_a_grant_throws() {
        final var stranger = new EnforcingProjectAccess(STRANGER, null);

        assertThrows(JsThrowException.class,
                () -> stranger.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("bump"), stateTo("x")));
    }

    @Test
    public void test_a_script_updates_where_and_reads_the_count() {
        seed("ujs1", "from-script");
        final var source = "import db from 'db'; return db.updateWhere('" + TestGlobals.PROJECT + "', '"
                + TestGlobals.COLL
                + "', {fieldOperatorType: 'EQUALS', field: 'tag', value: 'from-script'}, {state: 'scripted'});";

        final var result = new SimpleJs().run(source,
                new SimpleHostBindings(new JsonObject(), admin, null, ResourceLimits.unlimited()));

        assertFalse(result.isError());
        assertEquals(1.0, result.getValue().asJsonNumber().getValue().doubleValue());
        assertEquals("scripted", field("ujs1", "state"));
    }

    private JsonObject stored(String id) {
        return admin.findById(TestGlobals.PROJECT, TestGlobals.COLL, id);
    }

    @Test
    public void test_update_changes_single_fields_of_every_match() {
        seed("uf1", "fields");
        seed("uf2", "fields");

        assertEquals(2L, admin.update(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("fields"),
                document("{" + increment("views", 2) + ",'unset':['kept']}")));

        assertEquals(document("{'_id':'uf2','tag':'fields','views':2}"), stored("uf2"));
        assertEquals(0L,
                admin.update(TestGlobals.PROJECT, TestGlobals.COLL, tagIs("absent"), document("{'unset':['kept']}")));
    }

    @Test
    public void test_update_by_id_tells_a_missing_document_from_a_refusal() {
        seed("ui1", "byid");
        final var views = document("{" + increment("views", 1) + "}");

        assertTrue(admin.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "ui1", views));
        assertTrue(admin.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "ui1", views));
        assertFalse(admin.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "nobody", views));

        assertEquals(2, stored("ui1").get("views").asJsonNumber().doubleValue());
        final var onText = document("{" + increment("tag", 1) + "}");
        assertThrows(JsThrowException.class,
                () -> admin.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "ui1", onText));
        assertThrows(JsThrowException.class, () -> admin.updateById(TestGlobals.PROJECT, "neverCreated", "ui1", views));
        final var stranger = new EnforcingProjectAccess(STRANGER, null);
        assertThrows(JsThrowException.class,
                () -> stranger.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "ui1", views));
    }
}
