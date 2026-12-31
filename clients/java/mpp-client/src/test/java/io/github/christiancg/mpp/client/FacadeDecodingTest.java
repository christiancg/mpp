package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.admin.TriggerRunStatus;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.files.StaticMountDefinition;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.query.Filters;
import io.github.christiancg.mpp.client.query.Update;
import io.github.christiancg.mpp.client.scripting.EntrypointDefinition;
import io.github.christiancg.mpp.client.scripting.EntrypointMethod;
import io.github.christiancg.mpp.client.scripting.MiddlewareCriteria;
import io.github.christiancg.mpp.client.scripting.MiddlewareDefinition;
import io.github.christiancg.mpp.client.scripting.MiddlewareMatch;
import io.github.christiancg.mpp.client.scripting.MiddlewarePhase;
import io.github.christiancg.mpp.client.scripting.ProcedureDefinition;
import io.github.christiancg.mpp.client.scripting.ScheduleDefinition;
import io.github.christiancg.mpp.client.scripting.TriggerDefinition;
import io.github.christiancg.mpp.client.scripting.TriggerEvent;
import io.github.christiancg.mpp.client.shared.SharedModuleDefinition;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class FacadeDecodingTest {
    private final Recorder recorder = new Recorder();

    @BeforeEach
    public void replyWithFixtures() {
        final Map<String, ObjectNode> byType = new HashMap<>();
        ProtocolFixtures.responses().stream()
                .filter(fixture -> fixture.name().startsWith("ok.") && !fixture.name().equals("ok.aggregate_count"))
                .forEach(fixture -> {
                    final var frame = (ObjectNode) fixture.body().get("frame");
                    byType.putIfAbsent(frame.get("type").asString(), frame);
                });
        recorder.channel.replyWith(request -> byType.get(request.get("type").asString()).deepCopy());
    }

    @Test
    public void test_data_replies_decode() {
        final var saved = recorder.orders.save(Document.of("_id", "o-1"));
        assertEquals("o-1", saved.id());
        assertTrue(saved.inserted());
        final var bulk = recorder.orders.bulkSave(List.of(Document.of("_id", "o-1")));
        assertEquals(List.of("o-2"), bulk.insertedIds());
        assertEquals(List.of("o-1"), bulk.updatedIds());
        assertEquals(List.of("o-2"), recorder.orders.bulkInsert(List.of(Document.of("total", 1))).insertedIds());
        assertEquals("o-1", recorder.orders.findById("o-1").orElseThrow().id().orElseThrow());
        assertEquals(2, recorder.orders.query().toList().size());
        assertEquals("o-1", recorder.orders.query().first().orElseThrow().id().orElseThrow());
        assertEquals("o-1", recorder.orders.query().toDocuments().get(0).id().orElseThrow());
        final var analysis = recorder.orders.query().analyze();
        assertEquals(2, analysis.results().size());
        assertEquals("shop", recorder.orders.projectName());
        assertEquals("orders", recorder.orders.name());
    }

    @Test
    public void test_a_rejected_trigger_test_decodes_its_reason_and_stack() {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(fixture -> fixture.name().equals("ok.test_trigger_reject")).findFirst().orElseThrow().body()
                .get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
        final var tested = recorder.orders.triggers().test("guard", TriggerEvent.CREATED, Document.of("_id", "o-1"));
        assertEquals("REJECT", tested.decision());
        assertTrue(tested.document().isEmpty());
        assertEquals("Before trigger 'guard' rejected this write: Error: total missing", tested.reason().orElseThrow());
        assertEquals(List.of("default (main:2:33)", "main"), tested.stack());
        assertEquals(List.of("checking o-1"), tested.logs());
    }

    @Test
    public void test_a_conditional_delete_reply_decodes_its_count() {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(fixture -> fixture.name().equals("ok.delete_where")).findFirst().orElseThrow().body()
                .get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
        assertEquals(3, recorder.orders.deleteWhere(Filters.field("status").eq("archived")));
    }

    @Test
    public void test_an_insert_reply_decodes_like_a_save_and_a_taken_id_raises_a_conflict() {
        final var inserted = recorder.orders.insert(Document.of("_id", "o-1", "status", "new"));
        assertEquals("o-1", inserted.id());
        assertTrue(inserted.inserted());
        assertTrue(recorder.channel.last().get("failOnUpdate").asBoolean());
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(fixture -> fixture.name().equals("errors.409_18")).findFirst().orElseThrow().body()
                .get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
        final var error = assertThrows(ConflictException.class,
                () -> recorder.orders.insert(Document.of("_id", "o-1", "status", "new")));
        assertTrue(error.hasCode(ErrorCode.DOCUMENT_ALREADY_EXISTS));
        assertFalse(ErrorCode.DOCUMENT_ALREADY_EXISTS.isRetryable());
    }

    @Test
    public void test_a_conditional_update_reply_decodes_its_count_and_maps_its_patch() {
        final var frame = (ObjectNode) ProtocolFixtures.responses().stream()
                .filter(fixture -> fixture.name().equals("ok.save_where")).findFirst().orElseThrow().body()
                .get("frame");
        recorder.channel.replyWith(request -> frame.deepCopy());
        final var pending = Filters.field("status").eq("pending");
        assertEquals(3, recorder.orders.updateWhere(pending, Map.of("status", "expired")));
        assertEquals("expired", recorder.channel.last().get("document").get("status").asString());
        assertEquals(3, recorder.orders.updateWhere(pending, new Expiry("o-1", "expired")));
        final var mapped = recorder.channel.last().get("document");
        assertEquals("o-1", mapped.get("_id").asString());
        assertFalse(mapped.has("id"));
        assertEquals("pending", recorder.channel.last().get("condition").get("value").asString());
    }

    @Test
    public void test_a_field_update_decodes_its_count_maps_its_values_and_sends_only_what_it_has() {
        recorder.channel.replyWith(request -> request.objectNode().put("status", "OK").put("updatedCount", 2));
        final var pending = Filters.field("status").eq("pending");
        assertEquals(2, recorder.orders.update(pending,
                Update.create().set("at", LocalDateTime.of(2024, 1, 1, 10, 0)).set("by", new Expiry("o-1", "late"))));
        final var sent = recorder.channel.last();
        assertEquals("#datetime(2024-01-01T10:00)", sent.get("set").get(0).get("value").asString());
        assertEquals("late", sent.get("set").get(1).get("value").get("status").asString());
        assertFalse(sent.has("unset"));
        assertFalse(sent.has("document"));
        recorder.orders.updateById("o-1", Update.create().unset("x"));
        assertFalse(recorder.channel.last().has("set"));
        assertEquals("o-1", recorder.channel.last().get("_id").asString());
    }

    @Test
    public void test_an_empty_update_and_a_bad_id_are_refused_before_sending() {
        final var pending = Filters.field("status").eq("pending");
        final var change = Update.create().set("a", 1);
        assertThrows(IllegalArgumentException.class, () -> recorder.orders.update(pending, Update.create()));
        assertThrows(IllegalArgumentException.class, () -> recorder.orders.updateById("o-1", Update.create()));
        assertThrows(IllegalArgumentException.class, () -> recorder.orders.updateById("not an id", change));
        assertTrue(recorder.channel.requests().isEmpty());
    }

    @Test
    public void test_an_update_of_a_missing_id_raises_not_found() {
        recorder.channel
                .replyWith(request -> request.objectNode().put("status", "NOT_FOUND").put("errorCode", "404-2"));
        final var error = assertThrows(NotFoundException.class,
                () -> recorder.orders.updateById("gone", Update.create().set("a", 1)));
        assertTrue(error.hasCode(ErrorCode.DOCUMENT_NOT_FOUND));
    }

    @Test
    public void test_ddl_index_and_schema_replies_decode() {
        assertEquals(List.of("orders"), recorder.shop.listCollections());
        assertEquals("shop", recorder.shop.name());
        assertEquals(List.of("email"), recorder.orders.indexes().reindex("email").rebuiltFields());
        assertTrue(recorder.orders.indexes().reindex().primaryKeyEntryCount().isEmpty());
        assertEquals(List.of("w"), recorder.orders.schema().save(Document.of("type", "object")));
        assertEquals("object", recorder.orders.schema().get().orElseThrow().getString("type").orElseThrow());
        assertEquals(1,
                recorder.shop.stats().getDocument("memory").orElseThrow().getLong("userCacheBytes").orElseThrow());
    }

    @Test
    public void test_scripting_replies_decode() {
        final var run = recorder.shop.runScript("return 1;");
        assertEquals(Map.of("n", 1), run.value());
        assertEquals(List.of("x"), run.logs());
        assertFalse(run.logsTruncated());
        assertTrue(run.runId().isPresent());
        assertEquals(42, recorder.shop.procedures().call("recalc").value());
        assertEquals(4, recorder.shop.procedures().save(ProcedureDefinition.builder("p", "return 1;").build()));
        final var procedure = recorder.shop.procedures().list().get(0);
        assertEquals("recalc", procedure.name());
        assertEquals(4, procedure.version());
        assertTrue(procedure.enabled());
        final var saved = recorder.orders.triggers()
                .save(TriggerDefinition.builder("t", "p").events(TriggerEvent.CREATED).build());
        assertEquals(2, saved.version());
        assertEquals("alice", saved.definer());
        assertEquals("audit", recorder.orders.triggers().list().get(0).name());
        assertEquals("AFTER", recorder.shop.listTriggers().get(0).timing());
        assertEquals("orders", recorder.shop.listTriggers().get(0).collection().orElseThrow());
        final var tested = recorder.orders.triggers().test("t", TriggerEvent.CREATED, Document.of("_id", "o-1"));
        assertEquals("REPLACE", tested.decision());
        assertTrue(tested.document().isPresent());
        assertTrue(tested.reason().isEmpty());
        assertEquals(List.of(), tested.stack());
        assertEquals(3, recorder.shop.schedules().save(ScheduleDefinition.builder("s", "p").cron("* * * * *").build()));
        assertEquals("nightly", recorder.shop.schedules().list().get(0).name());
    }

    @Test
    public void test_entrypoint_replies_decode() {
        final var saved = recorder.shop.entrypoints()
                .save(EntrypointDefinition.builder("e", EntrypointMethod.GET, "/e").procedureName("p").build());
        assertEquals(1, saved.version());
        assertEquals(3, saved.procedureVersion());
        final var entrypoint = recorder.shop.entrypoints().list().get(0);
        assertEquals("getOrder", entrypoint.name());
        assertEquals("GET", entrypoint.method());
        assertEquals("/orders/{id}", entrypoint.path());
        assertEquals("/shop/orders/{id}", entrypoint.url());
        assertEquals("", entrypoint.procedureName());
        assertTrue(entrypoint.enabled());
        assertEquals(0, entrypoint.timeoutMs());
        assertEquals(0, entrypoint.version());
        assertTrue(entrypoint.definer().isEmpty());
        assertTrue(entrypoint.description().isEmpty());
        assertTrue(entrypoint.disabledReason().isEmpty());
        assertFalse(entrypoint.live());
        assertTrue(recorder.shop.entrypoints().list().get(1).live());
        assertEquals(12, recorder.shop.entrypoints().closeLiveStreams("orderLive"));
        assertEquals("orderLive", recorder.channel.last().get("entrypointName").asString());
        assertEquals(12, recorder.shop.entrypoints().closeLiveStreams());
        assertEquals("shop", recorder.channel.last().get("project").asString());
        assertFalse(recorder.channel.last().has("entrypointName"));
    }

    @Test
    public void test_an_entrypoint_row_decodes_every_field() {
        final var row = Document.of("name", "e", "method", "POST", "path", "/e", "url", "/shop/e", "procedureName", "p",
                "timeoutMs", 5000, "enabled", false, "version", 3, "definer", "alice", "description", "d",
                "disabledReason", "definer deleted", "live", true);
        final var entrypoint = Descriptors.entrypoint(row);
        assertEquals("p", entrypoint.procedureName());
        assertEquals(5000, entrypoint.timeoutMs());
        assertFalse(entrypoint.enabled());
        assertTrue(entrypoint.live());
        assertEquals(3, entrypoint.version());
        assertEquals("alice", entrypoint.definer().orElseThrow());
        assertEquals("d", entrypoint.description().orElseThrow());
        assertEquals("definer deleted", entrypoint.disabledReason().orElseThrow());
        assertEquals(row, entrypoint.raw());
    }

    @Test
    public void test_middleware_replies_decode() {
        final var saved = recorder.shop.middlewares()
                .save(MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).procedureName("p").build());
        assertEquals(1, saved.version());
        assertEquals(2, saved.procedureVersion());
        final var middleware = recorder.shop.middlewares().list().get(0);
        assertEquals("auth", middleware.name());
        assertEquals("INGRESS", middleware.phase());
        assertEquals(10, middleware.order());
        assertEquals("checkToken", middleware.procedureName());
        assertTrue(middleware.match().isEmpty());
        assertTrue(middleware.enabled());
        assertEquals(0, middleware.timeoutMs());
        assertEquals(0, middleware.version());
        assertTrue(middleware.definer().isEmpty());
        assertTrue(middleware.description().isEmpty());
        assertTrue(middleware.disabledReason().isEmpty());
    }

    @Test
    public void test_a_middleware_row_decodes_every_field() {
        final var row = Document.parse("""
                {"name":"cors","phase":"EGRESS","order":-1,"match":{"methods":["POST","DELETE"],"pathPrefix":"/orders",
                "exclude":[{"entrypoints":["listOrders"]},{"methods":["GET"],"pathPrefix":"/orders/public"}]},
                "procedureName":"p","timeoutMs":2000,"enabled":false,"version":3,"definer":"alice","description":"d",
                "disabledReason":"definer deleted"}""");
        final var middleware = Descriptors.middleware(row);
        assertEquals("EGRESS", middleware.phase());
        assertEquals(-1, middleware.order());
        assertEquals(
                MiddlewareMatch.builder().methods(EntrypointMethod.POST, EntrypointMethod.DELETE).pathPrefix("/orders")
                        .exclude(MiddlewareCriteria.builder().entrypoints("listOrders").build(), MiddlewareCriteria
                                .builder().methods(EntrypointMethod.GET).pathPrefix("/orders/public").build())
                        .build(),
                middleware.match().orElseThrow());
        assertEquals(2000, middleware.timeoutMs());
        assertFalse(middleware.enabled());
        assertEquals(3, middleware.version());
        assertEquals("alice", middleware.definer().orElseThrow());
        assertEquals("d", middleware.description().orElseThrow());
        assertEquals("definer deleted", middleware.disabledReason().orElseThrow());
        assertEquals(row, middleware.raw());
    }

    @Test
    public void test_a_middleware_match_skips_unknown_methods_and_non_object_rules() {
        final var row = Document.parse(
                "{\"name\":\"m\",\"match\":{\"methods\":[\"GET\",\"TRACE\"],\"exclude\":[1,{\"methods\":[\"BREW\"],\"entrypoints\":[\"e\"]}]}}");
        final var match = Descriptors.middleware(row).match().orElseThrow();
        assertEquals(List.of(EntrypointMethod.GET), match.methods());
        assertEquals(1, match.exclude().size());
        assertTrue(match.exclude().get(0).methods().isEmpty());
        assertEquals(List.of("e"), match.exclude().get(0).entrypoints());
    }

    @Test
    public void test_a_middleware_match_without_exclude_decodes_to_an_empty_exclude() {
        final var row = Document.parse("{\"name\":\"m\",\"match\":{\"pathPrefix\":\"/a\"}}");
        final var match = Descriptors.middleware(row).match().orElseThrow();
        assertEquals("/a", match.pathPrefix().orElseThrow());
        assertTrue(match.methods().isEmpty());
        assertTrue(match.entrypoints().isEmpty());
        assertTrue(match.exclude().isEmpty());
    }

    @Test
    public void test_static_mount_replies_decode() {
        final var saved = recorder.shop.staticMounts()
                .save(StaticMountDefinition.builder("site", "/", "/public").build());
        assertEquals(1, saved.version());
        final var mount = recorder.shop.staticMounts().list().get(0);
        assertEquals("site", mount.name());
        assertEquals("/", mount.pathPrefix());
        assertEquals("/public", mount.directory());
        assertEquals("index.html", mount.indexFile().orElseThrow());
        assertTrue(mount.fallbackFile().isEmpty());
        assertEquals("no-cache", mount.cacheControl());
        assertFalse(mount.serveHidden());
        assertTrue(mount.enabled());
        assertEquals("/shop", mount.url());
        assertEquals(1, mount.version());
        assertEquals("admin", mount.definer().orElseThrow());
        assertTrue(mount.description().isEmpty());
        assertEquals(Instant.ofEpochMilli(1795553577765L), mount.createdAt());
        assertEquals(Instant.ofEpochMilli(1795553577765L), mount.updatedAt());
        assertTrue(mount.updatedBy().isEmpty());
        assertTrue(mount.disabledReason().isEmpty());
    }

    @Test
    public void test_a_static_mount_row_decodes_every_field_and_defaults_the_missing_ones() {
        final var row = Document.parse("""
                {"name":"docs","pathPrefix":"/docs","directory":"/site","indexFile":null,"fallbackFile":"404.html",
                "cacheControl":"max-age=60","serveHidden":true,"enabled":false,"definer":"alice","description":"d",
                "version":4,"createdAt":1000,"updatedAt":2000,"updatedBy":"bob","disabledReason":"definer deleted",
                "url":"/shop/docs"}""");
        final var mount = Descriptors.staticMount(row);
        assertTrue(mount.indexFile().isEmpty());
        assertEquals("404.html", mount.fallbackFile().orElseThrow());
        assertEquals("max-age=60", mount.cacheControl());
        assertTrue(mount.serveHidden());
        assertFalse(mount.enabled());
        assertEquals("/shop/docs", mount.url());
        assertEquals(4, mount.version());
        assertEquals("d", mount.description().orElseThrow());
        assertEquals(Instant.ofEpochMilli(1000), mount.createdAt());
        assertEquals(Instant.ofEpochMilli(2000), mount.updatedAt());
        assertEquals("bob", mount.updatedBy().orElseThrow());
        assertEquals("definer deleted", mount.disabledReason().orElseThrow());
        assertEquals(row, mount.raw());
        final var bare = Descriptors.staticMount(Document.parse("{\"name\":\"m\"}"));
        assertEquals("", bare.pathPrefix());
        assertTrue(bare.enabled());
        assertFalse(bare.serveHidden());
        assertEquals(Instant.EPOCH, bare.createdAt());
        assertTrue(bare.definer().isEmpty());
    }

    @Test
    public void test_shared_module_replies_decode() {
        final var saved = recorder.sharedModules
                .save(SharedModuleDefinition.builder("postgres", "export const one = 1;").projects("shop").build());
        assertEquals(1, saved.version());
        final var module = recorder.sharedModules.list().get(0);
        assertEquals("postgres", module.name());
        assertEquals(1, module.version());
        assertTrue(module.enabled());
        assertFalse(module.allProjects());
        assertEquals(List.of("shop"), module.projects());
        assertTrue(module.description().isEmpty());
        assertTrue(module.sourceHash().isEmpty());
        assertTrue(module.source().isEmpty());
        assertTrue(module.updatedBy().isEmpty());
    }

    @Test
    public void test_a_shared_module_row_decodes_every_field_and_defaults_the_missing_ones() {
        final var row = Document.parse("""
                {"name":"text","description":"helpers","allProjects":true,"projects":[],"sourceHash":"abc",
                "source":"export const one = 1;","version":3,"enabled":false,"createdAt":1000,"updatedAt":2000,
                "updatedBy":"admin"}""");
        final var module = Descriptors.sharedModule(row);
        assertEquals("text", module.name());
        assertEquals("helpers", module.description().orElseThrow());
        assertTrue(module.allProjects());
        assertTrue(module.projects().isEmpty());
        assertEquals("abc", module.sourceHash().orElseThrow());
        assertEquals("export const one = 1;", module.source().orElseThrow());
        assertEquals(3, module.version());
        assertFalse(module.enabled());
        assertEquals(Instant.ofEpochMilli(1000), module.createdAt());
        assertEquals(Instant.ofEpochMilli(2000), module.updatedAt());
        assertEquals("admin", module.updatedBy().orElseThrow());
        assertEquals(row, module.raw());
        final var bare = Descriptors.sharedModule(Document.parse("{\"name\":\"m\"}"));
        assertTrue(bare.enabled());
        assertFalse(bare.allProjects());
        assertTrue(bare.projects().isEmpty());
        assertEquals(0, bare.version());
        assertEquals(Instant.EPOCH, bare.updatedAt());
    }

    @Test
    public void test_list_shared_module_variants_send_their_fields() {
        recorder.sharedModules.list(true);
        assertTrue(recorder.channel.last().get("includeSource").asBoolean());
        assertFalse(recorder.channel.last().has("project"));
        recorder.sharedModules.list("shop");
        assertEquals("shop", recorder.channel.last().get("project").asString());
        assertFalse(recorder.channel.last().has("includeSource"));
    }

    @Test
    public void test_admin_replies_decode() {
        final var scriptRuns = recorder.admin.scriptRuns().list();
        assertEquals("RUN_SCRIPT", scriptRuns.get(0).kind());
        assertTrue(recorder.admin.scriptRuns().cancel("r"));
        assertEquals(12, recorder.admin.scriptRuns().closeLiveStreams());
        assertEquals("CLOSE_LIVE_STREAMS", recorder.channel.last().get("type").asString());
        assertFalse(recorder.channel.last().has("project"));
        final var runs = recorder.admin.triggerRuns().list(TriggerRunStatus.DEAD_LETTERED);
        assertEquals("DEAD_LETTERED", runs.get(0).status());
        assertTrue(recorder.admin.triggerRuns().resolve("r",
                io.github.christiancg.mpp.client.admin.TriggerRunDecision.REPLAY));
        final var users = recorder.admin.users().list();
        assertEquals("alice", users.get(0).username());
        assertTrue(users.get(0).admin());
        final var transactions = recorder.admin.transactions().list();
        assertEquals(42000, transactions.get(0).ageMs());
        assertEquals("550e8400-e29b-41d4-a716-446655440000", transactions.get(0).transactionId());
    }

    @Test
    public void test_a_trigger_run_row_decodes_its_trigger_and_procedure() {
        recorder.channel.replyWith(request -> {
            final var reply = request.objectNode().put("status", "OK");
            reply.putArray("runs").addObject().put("triggerRunId", "8f0e").put("triggerName", "auditOrders")
                    .put("procedureName", "audit");
            return reply;
        });
        final var run = recorder.admin.triggerRuns().list().get(0);
        assertEquals("8f0e", run.triggerRunId());
        assertEquals("auditOrders", run.triggerName().orElseThrow());
        assertEquals("audit", run.procedureName().orElseThrow());
    }

    @Test
    public void test_a_script_run_row_decodes_its_node_id_and_a_schedule_row_its_next_run() {
        final var run = Descriptors
                .scriptRun(Document.parse("{\"runId\":\"r-1\",\"nodeId\":\"n1\",\"kind\":\"SERVICE\"}"));
        assertEquals("n1", run.nodeId().orElseThrow());
        assertTrue(Descriptors.scriptRun(Document.parse("{\"runId\":\"r-1\"}")).nodeId().isEmpty());
        assertEquals(Instant.ofEpochMilli(1_500),
                Descriptors.schedule(Document.parse("{\"name\":\"s\",\"nextRunAt\":1500}")).nextRunAt().orElseThrow());
        assertTrue(Descriptors.schedule(Document.parse("{\"name\":\"s\",\"nextRunAt\":null}")).nextRunAt().isEmpty());
    }

    private record Expiry(String id, String status) {
    }
}
