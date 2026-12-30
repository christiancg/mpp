package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.ccg.mpp.client.FileRequests;
import org.ccg.mpp.client.Requests;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.junit.jupiter.api.Test;

public class RequestsTest {
    private final EJson eJson = IocContainer.get(EJson.class);

    private String json(JsonObject request) {
        return eJson.toJson(request);
    }

    private JsonObject parse(String json) {
        return eJson.fromJson(json, JsonObject.class);
    }

    @Test
    public void test_authenticate() {
        assertEquals("{\"type\":\"AUTHENTICATE\",\"username\":\"admin\",\"password\":\"pw\"}",
                json(Requests.authenticate("admin", "pw")));
    }

    @Test
    public void test_connection_level_requests() {
        assertEquals("{\"type\":\"CLOSE_CONNECTION\"}", json(Requests.close()));
        assertEquals("{\"type\":\"LIST_PROJECTS\"}", json(Requests.listProjects()));
        assertEquals("{\"type\":\"GET_PROJECT_STATS\"}", json(Requests.stats()));
        assertEquals("{\"type\":\"SERVER_INFO\"}", json(Requests.serverInfo()));
    }

    @Test
    public void test_project_requests() {
        assertEquals("{\"type\":\"LIST_COLLECTIONS\",\"project\":\"shop\"}", json(Requests.listCollections("shop")));
        assertEquals("{\"type\":\"CREATE_PROJECT\",\"project\":\"shop\"}", json(Requests.createProject("shop")));
        assertEquals("{\"type\":\"LIST_TRIGGERS\",\"project\":\"shop\"}", json(Requests.listTriggers("shop")));
        assertEquals("{\"type\":\"LIST_PROCEDURES\",\"project\":\"shop\",\"includeSource\":true}",
                json(Requests.listProcedures("shop", true)));
        assertEquals("{\"type\":\"LIST_SCHEDULES\",\"project\":\"shop\",\"includeArgs\":false}",
                json(Requests.listSchedules("shop", false)));
        assertEquals("{\"type\":\"LIST_ENTRYPOINTS\",\"project\":\"shop\"}", json(Requests.listEntrypoints("shop")));
        assertEquals("{\"type\":\"LIST_MIDDLEWARES\",\"project\":\"shop\"}", json(Requests.listMiddlewares("shop")));
    }

    @Test
    public void test_collection_requests() {
        assertEquals("{\"type\":\"CREATE_COLLECTION\",\"project\":\"shop\",\"collection\":\"orders\"}",
                json(Requests.createCollection("shop", "orders")));
        assertEquals("{\"type\":\"GET_SCHEMA\",\"project\":\"shop\",\"collection\":\"orders\"}",
                json(Requests.getSchema("shop", "orders")));
        assertEquals(
                "{\"type\":\"CREATE_INDEX\",\"project\":\"shop\",\"collection\":\"orders\","
                        + "\"fields\":[\"customer\",\"total\"]}",
                json(Requests.createIndexes("shop", "orders", List.of("customer", "total"))));
        assertEquals(
                "{\"type\":\"SAVE_SCHEMA\",\"project\":\"shop\",\"collection\":\"orders\","
                        + "\"schema\":{\"type\":\"object\"}}",
                json(Requests.saveSchema("shop", "orders", parse("{\"type\":\"object\"}"))));
    }

    @Test
    public void test_start_snapshot() {
        assertEquals("{\"type\":\"START_SNAPSHOT\",\"project\":\"shop\",\"collections\":[\"orders\",\"leads\"]}",
                json(Requests.startSnapshot("shop", List.of("orders", "leads"))));
    }

    @Test
    public void test_read_snapshot_from_the_start_and_after_an_id() {
        assertEquals(
                "{\"type\":\"READ_SNAPSHOT\",\"project\":\"shop\",\"collection\":\"orders\","
                        + "\"snapshotId\":\"s1\",\"limit\":1000}",
                json(Requests.readSnapshot("shop", "orders", "s1", null, 1000)));
        assertEquals(
                "{\"type\":\"READ_SNAPSHOT\",\"project\":\"shop\",\"collection\":\"orders\","
                        + "\"snapshotId\":\"s1\",\"after\":\"o-9\",\"limit\":10}",
                json(Requests.readSnapshot("shop", "orders", "s1", "o-9", 10)));
    }

    @Test
    public void test_release_snapshot() {
        assertEquals("{\"type\":\"RELEASE_SNAPSHOT\",\"project\":\"shop\",\"snapshotId\":\"s1\"}",
                json(Requests.releaseSnapshot("shop", "s1")));
    }

    @Test
    public void test_bulk_save() {
        final var documents = new JsonArray();
        documents.add(parse("{\"_id\":\"o1\",\"at\":\"#datetime(2026-01-01T00:00:00)\"}"));
        assertEquals(
                "{\"type\":\"BULK_SAVE\",\"project\":\"shop\",\"collection\":\"orders\","
                        + "\"documents\":[{\"_id\":\"o1\",\"at\":\"#datetime(2026-01-01T00:00:00)\"}]}",
                json(Requests.bulkSave("shop", "orders", documents)));
    }

    @Test
    public void test_save_procedure_keeps_the_source() {
        final var listed = parse("{\"name\":\"total\",\"source\":\"export default 1;\",\"sourceHash\":\"ab\","
                + "\"description\":\"sums\",\"enabled\":false,\"version\":4,\"createdAt\":1,\"updatedAt\":2,"
                + "\"updatedBy\":\"bob\"}");
        assertEquals(
                "{\"type\":\"SAVE_PROCEDURE\",\"project\":\"shop\",\"name\":\"total\","
                        + "\"source\":\"export default 1;\",\"description\":\"sums\",\"enabled\":false}",
                json(Requests.saveProcedureFrom("shop", listed)));
    }

    @Test
    public void test_save_trigger_drops_version_definer_and_audit_fields() {
        final var listed = parse("{\"name\":\"audit\",\"events\":[\"CREATED\"],\"procedureName\":\"total\","
                + "\"mode\":\"DOCUMENT\",\"timing\":\"AFTER\",\"allowCascade\":false,\"enabled\":true,"
                + "\"definer\":\"bob\",\"version\":3,\"createdAt\":1,\"updatedAt\":2,\"disabledReason\":null,"
                + "\"collection\":\"orders\"}");
        assertEquals("{\"type\":\"SAVE_TRIGGER\",\"project\":\"shop\",\"collection\":\"orders\","
                + "\"name\":\"audit\",\"events\":[\"CREATED\"],\"procedureName\":\"total\",\"mode\":\"DOCUMENT\","
                + "\"timing\":\"AFTER\",\"allowCascade\":false,\"enabled\":true}",
                json(Requests.saveTriggerFrom("shop", listed)));
    }

    @Test
    public void test_save_trigger_keeps_its_timeout() {
        final var listed = parse("{\"name\":\"notify\",\"events\":[\"CREATED\"],\"procedureName\":\"total\","
                + "\"timeoutMs\":15000,\"enabled\":true,\"collection\":\"orders\"}");
        assertEquals("{\"type\":\"SAVE_TRIGGER\",\"project\":\"shop\",\"collection\":\"orders\","
                + "\"name\":\"notify\",\"events\":[\"CREATED\"],\"procedureName\":\"total\",\"timeoutMs\":15000,"
                + "\"enabled\":true}", json(Requests.saveTriggerFrom("shop", listed)));
    }

    @Test
    public void test_save_schedule_keeps_args_and_cron_or_interval() {
        final var cron = parse("{\"name\":\"nightly\",\"procedureName\":\"total\",\"cron\":\"0 3 * * *\","
                + "\"intervalMs\":0,\"args\":{\"limit\":7},\"timeoutMs\":0,\"enabled\":true,\"definer\":\"bob\","
                + "\"version\":2,\"nextRunAt\":5,\"nodeId\":\"n1\"}");
        assertEquals("{\"type\":\"SAVE_SCHEDULE\",\"project\":\"shop\",\"name\":\"nightly\","
                + "\"procedureName\":\"total\",\"cron\":\"0 3 * * *\",\"args\":{\"limit\":7},\"timeoutMs\":0,"
                + "\"enabled\":true}", json(Requests.saveScheduleFrom("shop", cron)));
        final var interval = parse("{\"name\":\"tick\",\"procedureName\":\"total\",\"intervalMs\":60000,"
                + "\"args\":{},\"timeoutMs\":500,\"description\":\"every minute\",\"enabled\":false}");
        assertEquals(
                "{\"type\":\"SAVE_SCHEDULE\",\"project\":\"shop\",\"name\":\"tick\","
                        + "\"procedureName\":\"total\",\"intervalMs\":60000,\"args\":{},\"timeoutMs\":500,"
                        + "\"description\":\"every minute\",\"enabled\":false}",
                json(Requests.saveScheduleFrom("shop", interval)));
    }

    @Test
    public void test_make_directory_creates_its_parents_and_delete_file_is_recursive() {
        assertEquals("{\"type\":\"MAKE_DIRECTORY\",\"project\":\"shop\",\"path\":\"/a/b\",\"createParents\":true}",
                json(FileRequests.makeDirectory("shop", "/a/b")));
        assertEquals("{\"type\":\"DELETE_FILE\",\"project\":\"shop\",\"path\":\"/a/b\",\"recursive\":true}",
                json(FileRequests.deleteFile("shop", "/a/b")));
    }
}
