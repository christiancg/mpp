package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.IndexPriors;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProjectStatsHelper;
import org.ccg.mpp.ops.index.IndexedValue;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.DropIndexRequest;
import org.ccg.mpp.ops.req.ReindexRequest;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.GetProjectStatsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ReindexResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.TextIndexName;
import org.junit.jupiter.api.Test;

public class TextIndexOperationsTest extends FilterResolutionSupport {
    private static final String BODY = "body";
    private static final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    private static JsonObject document(String id, String body) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        object.add(BODY, new JsonString(body));
        return object;
    }

    private static void save(JsonObject... documents) {
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(List.of(documents));
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private static OperationResponse createText() {
        final var request = new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, BODY);
        request.setText(true);
        return processor.processMessage(request);
    }

    private static List<String> text(String query, TextMatchMode mode, boolean prefix) throws Exception {
        return ids(new FilterAggregationStep(new TextFieldOperator(BODY, new JsonString(query), mode, prefix)));
    }

    private static JsonObject statsOfTheCollection() throws Exception {
        AdminOperationHelper.saveUserEntry(new AdminUserEntry("text_admin", "hash", true, new HashSet<>(),
                new HashMap<>(), new HashMap<>(), new HashMap<>()));
        final var stats = ((GetProjectStatsResponse) ProjectStatsHelper.processGetProjectStats("text_admin"))
                .getStats();
        for (final var project : stats.get("projects").asJsonArray()) {
            if (project.asJsonObject().get("name").asJsonString().getValue().equals(TestGlobals.PROJECT)) {
                for (final var coll : project.asJsonObject().get("collections").asJsonArray()) {
                    if (coll.asJsonObject().get("name").asJsonString().getValue().equals(TestGlobals.COLL)) {
                        return coll.asJsonObject();
                    }
                }
            }
        }
        throw new AssertionError("the collection has no stats");
    }

    @Test
    public void test_create_is_idempotent_and_lists_the_index_apart() throws Exception {
        save(document("a", "red fox"));

        assertEquals("Created text index for field: body", createText().getMessage());
        assertEquals(OperationStatus.OK, createText().getStatus());
        assertTrue(cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).getIndexes()
                .contains(TextIndexName.of(BODY)));

        final var stats = statsOfTheCollection();
        assertTrue(stats.get("indexes").asJsonArray().isEmpty());
        final var textIndexes = stats.get("textIndexes").asJsonArray();
        assertEquals(1, textIndexes.size());
        assertEquals(BODY, textIndexes.get(0).asJsonString().getValue());
        assertEquals(1, stats.get("indexCount").asJsonNumber().asInteger());
    }

    @Test
    public void test_a_text_index_refuses_unique_and_several_fields() {
        final var unique = new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, BODY);
        unique.setText(true);
        unique.setUnique(true);
        final var several = CreateIndexRequest.ofFields(TestGlobals.PROJECT, TestGlobals.COLL, List.of(BODY, "x"));
        several.setText(true);
        final var compound = new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, "a,b");
        compound.setText(true);

        for (final var request : List.of(unique, several, compound)) {
            assertFalse(RequestValidator.validate(request).isValid());
        }
        assertTrue(cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).getIndexes().isEmpty());
    }

    @Test
    public void test_reindex_rebuilds_every_index_of_the_named_field_and_drop_reaches_the_text_index_only()
            throws Exception {
        save(document("a", "red fox"), document("b", "blue fox"));
        createText();
        processor.processMessage(new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, BODY));
        final var reindex = new ReindexRequest(TestGlobals.PROJECT, TestGlobals.COLL, List.of(BODY));

        final var both = (ReindexResponse) processor.processMessage(reindex);
        assertEquals(OperationStatus.OK, both.getStatus());
        assertEquals(List.of(BODY, BODY), both.getRebuiltFields());
        assertEquals(List.of("a", "b"), text("fox", TextMatchMode.ALL, false));

        final var drop = new DropIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, BODY);
        drop.setText(true);
        assertEquals("Text index 'body' dropped successfully", processor.processMessage(drop).getMessage());
        assertEquals(Set.of(BODY), cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).getIndexes());
        final var fieldOnly = (ReindexResponse) processor.processMessage(reindex);
        assertEquals(List.of(BODY), fieldOnly.getRebuiltFields());
        assertEquals(List.of("a", "b"), text("fox", TextMatchMode.ALL, false));

        processor.processMessage(new DropIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, BODY));
        final var gone = processor.processMessage(reindex);
        assertEquals(OperationStatus.NOT_FOUND, gone.getStatus());
        assertTrue(gone.getMessage().endsWith(": " + BODY), gone.getMessage());
    }

    @Test
    public void test_reindex_of_a_field_with_only_a_text_index_rebuilds_it() throws Exception {
        save(document("a", "red fox"));
        createText();

        final var rebuilt = (ReindexResponse) processor
                .processMessage(new ReindexRequest(TestGlobals.PROJECT, TestGlobals.COLL, List.of(BODY), true));

        assertEquals(OperationStatus.OK, rebuilt.getStatus());
        assertEquals(List.of(BODY), rebuilt.getRebuiltFields());
        assertEquals(List.of("a"), text("fox", TextMatchMode.ALL, false));
    }

    @Test
    public void test_a_refused_text_index_is_kept_by_its_log_and_answers_from_its_files() throws Exception {
        final var configuration = Configuration.getInstance();
        final var original = TestUtils.getPrivateField(configuration, "cacheMaxBytes", Long.class);
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", Globals.CACHE_DISABLED);
        try {
            save(document("a", "red fox"), document("b", "blue fox"));
            createText();
            final var before = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document("a", "red fox"));
            save(document("a", "red hen"));
            final var after = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document("a", "red hen"));
            final var priors = Map.of(TextIndexName.of(BODY),
                    Objects.requireNonNull(IndexedValue.ofWords(before.getData().get(BODY))));

            IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, List.of("a"), 5_000,
                    IndexPriors.of(List.of(DocumentRef.of(after, priors))));

            final var log = new File(
                    TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL,
                    TestGlobals.COLL + "-body~text-String.idxlog");
            assertTrue(log.exists(), "the change went to the log alone");
            assertTrue(Files.readString(log.toPath()).contains("hen"));
            assertEquals(List.of("b"), text("fox", TextMatchMode.ALL, false));
            assertEquals(List.of("a"), text("hen", TextMatchMode.ALL, false));
            assertEquals(List.of("a", "b"), text("f h", TextMatchMode.ANY, true));
        } finally {
            TestUtils.setPrivateField(configuration, "cacheMaxBytes", original);
            IocContainer.get(Cache.class).userCache().evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }
}
