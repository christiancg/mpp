package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.ccg.mpp.bckg_ops.EventProcessorHelper;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.UserCache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.FilterOperatorHelper;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.DropIndexRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class IndexConsistencyTest {
    private static final String STATUS = "status";
    private Cache cache;
    private PendingIndexWrites pending;

    @BeforeEach
    public void setUp() throws IOException, NoSuchFieldException, IllegalAccessException, InterruptedException {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.createTestJoinCollection();
        cache = IocContainer.get(Cache.class);
        pending = IocContainer.get(PendingIndexWrites.class);
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    private void addDoc(String id, JsonBaseElement value) throws IOException {
        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString(id));
        obj.add(STATUS, value);
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj);
        entry.set_id(id);
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
    }

    private void enableIndex() throws InterruptedException {
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, STATUS);
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of(STATUS));
    }

    private Set<String> filterIds(JsonBaseElement value) throws IOException {
        final var operator = new FieldOperator(FieldOperatorType.EQUALS, "status", value);
        return FilterOperatorHelper.processOperator(operator, null, TestGlobals.PROJECT, TestGlobals.COLL)
                .map(o -> o.get(Globals.PK_FIELD).asJsonString().getValue()).collect(Collectors.toSet());
    }

    @Test
    public void test_background_indexing_converges_and_clears_pending() throws IOException, InterruptedException {
        addDoc("1", new JsonString("active"));
        enableIndex();
        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("2"));
        obj.addProperty("status", "active");
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj);
        entry.set_id("2");
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
        pending.mark(TestGlobals.PROJECT, TestGlobals.COLL, "2");

        runDocumentEvent(entry);

        assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).isEmpty());
        assertEquals(Set.of("1", "2"), filterIds(new JsonString("active")));
    }

    private void runDocumentEvent(DbEntry entry) throws IOException, InterruptedException {
        EventProcessorHelper
                .processEvent(new DocumentEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, entry));
    }

    private void saveViaProcessor(OperationProcessor processor, String id, String value) {
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString(id));
        obj.addProperty("status", value);
        save.setDocument(obj);
        // Mirror RequestParser, which derives the request _id from the object's PK so an existing id
        // is recognised as an update (without it, every save degrades to an insert).
        save.set_id(id);
        processor.processMessage(save);
    }

    @Test
    public void test_update_indexes_uses_current_doc_not_snapshot() throws IOException, InterruptedException {
        addDoc("1", new JsonString("B"));
        enableIndex();
        addDoc("1", new JsonString("C"));

        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "1");

        assertEquals(Set.of("1"), filterIds(new JsonString("C")));
        assertTrue(filterIds(new JsonString("B")).isEmpty());
    }

    @Test
    public void test_update_indexes_removes_when_doc_absent() throws IOException, InterruptedException {
        addDoc("1", new JsonString("active"));
        enableIndex();
        TestUtils.uncacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, "1");

        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "1");

        assertTrue(filterIds(new JsonString("active")).isEmpty());
    }

    @Test
    public void test_update_indexes_is_idempotent_across_reorder() throws IOException, InterruptedException {
        addDoc("1", new JsonString("old"));
        enableIndex();
        addDoc("1", new JsonString("new"));

        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "1");
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "1");

        assertEquals(Set.of("1"), filterIds(new JsonString("new")));
        assertTrue(filterIds(new JsonString("old")).isEmpty());
    }

    @Test
    public void test_bulk_update_indexes_mixed_present_and_absent() throws IOException, InterruptedException {
        addDoc("p", new JsonString("present"));
        addDoc("g", new JsonString("gone"));
        enableIndex();
        TestUtils.uncacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, "g");

        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, List.of("p", "g"));

        assertEquals(Set.of("p"), filterIds(new JsonString("present")));
        assertTrue(filterIds(new JsonString("gone")).isEmpty());
    }

    @Test
    public void test_bulk_update_indexes_keeps_both_docs_sharing_a_new_value()
            throws IOException, InterruptedException {
        addDoc("1", new JsonString("old"));
        enableIndex();
        addDoc("2", new JsonString("shared"));
        addDoc("3", new JsonString("shared"));

        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, List.of("2", "3"));

        assertEquals(Set.of("2", "3"), filterIds(new JsonString("shared")));
        assertEquals(Set.of("1"), filterIds(new JsonString("old")));
    }

    @Test
    public void test_bulk_update_indexes_keeps_three_docs_sharing_a_new_value()
            throws IOException, InterruptedException {
        addDoc("1", new JsonString("old"));
        enableIndex();
        addDoc("2", new JsonString("shared"));
        addDoc("3", new JsonString("shared"));
        addDoc("4", new JsonString("shared"));

        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, List.of("2", "3", "4"));

        assertEquals(Set.of("2", "3", "4"), filterIds(new JsonString("shared")));
    }

    @Test
    public void test_bulk_update_indexes_merges_into_an_existing_value_bucket()
            throws IOException, InterruptedException {
        addDoc("1", new JsonString("shared"));
        enableIndex();
        addDoc("2", new JsonString("shared"));
        addDoc("3", new JsonString("shared"));

        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, List.of("2", "3"));

        assertEquals(Set.of("1", "2", "3"), filterIds(new JsonString("shared")));
    }

    // A collection dropped while its index event is still queued must not crash background maintenance:
    // getIndexesForCollection returns empty for the missing collection, so updateIndexes/bulkUpdateIndexes
    // are clean no-ops instead of throwing an NPE.
    @Test
    public void test_update_indexes_is_noop_for_missing_collection() {
        assertDoesNotThrow(() -> IndexHelper.updateIndexes(TestGlobals.PROJECT, "nonexistent_coll", "1"));
        assertDoesNotThrow(
                () -> IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, "nonexistent_coll", List.of("1", "2")));
    }

    private Set<String> indexesOf() {
        return cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).getIndexes();
    }

    // CREATE_INDEX builds the index files and registers the field as a known index synchronously
    // (under the collection write lock), so the field is usable the instant the request returns —
    // no background event is required. Documents committed before the build are captured.
    @Test
    public void test_create_index_registers_field_and_indexes_existing_docs_synchronously() throws IOException {
        final var processor = new OperationProcessor();
        saveViaProcessor(processor, "1", "active");
        saveViaProcessor(processor, "2", "inactive");

        final var resp = processor
                .processMessage(new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, "status"));

        assertEquals(OperationStatus.OK, resp.getStatus());
        assertTrue(indexesOf().contains("status"));
        assertEquals(Set.of("1"), filterIds(new JsonString("active")));
        assertEquals(Set.of("2"), filterIds(new JsonString("inactive")));
    }

    @Test
    public void test_drop_index_unregisters_field_synchronously() {
        final var processor = new OperationProcessor();
        saveViaProcessor(processor, "1", "active");
        processor.processMessage(new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, "status"));
        assertTrue(indexesOf().contains("status"));

        final var resp = processor
                .processMessage(new DropIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, "status"));

        assertEquals(OperationStatus.OK, resp.getStatus());
        assertFalse(indexesOf().contains("status"));
    }

    // End-to-end: a delete and an update on a collection keep the in-memory primary-key index positions
    // consistent (OperationProcessor applies the compaction returned by the FileSystem), so survivors
    // still read back correctly from disk (positioned reads) after their documents are evicted.
    @Test
    public void test_delete_and_update_keep_positions_consistent() {
        final var processor = new OperationProcessor();
        saveViaProcessor(processor, "a", "alpha");
        saveViaProcessor(processor, "b", "beta");
        saveViaProcessor(processor, "c", "gamma");

        final var del = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        del.set_id("a");
        processor.processMessage(del);
        saveViaProcessor(processor, "b", "beta2");

        // Force positioned reads from disk for the survivors.
        cache.evictEntry(TestGlobals.PROJECT, TestGlobals.COLL, "b");
        cache.evictEntry(TestGlobals.PROJECT, TestGlobals.COLL, "c");

        assertEquals("gamma", readStatus(processor, "c"));
        assertEquals("beta2", readStatus(processor, "b"));
    }

    // A BULK_SAVE that updates the lexicographically-smallest existing _id (PK-index slot 0) must be
    // recognised as an update, not inserted as a duplicate (regression for the binarySearch > 0 bug).
    @Test
    public void test_bulk_save_updates_smallest_id_without_duplicate() throws Exception {
        final var processor = new OperationProcessor();
        saveViaProcessor(processor, "a", "alpha");
        saveViaProcessor(processor, "b", "beta");
        saveViaProcessor(processor, "c", "gamma");

        final var bulk = new org.ccg.mpp.ops.req.BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("a"));
        obj.addProperty("status", "alpha2");
        bulk.setDocuments(List.of(obj));
        final var resp = (org.ccg.mpp.ops.resp.BulkSaveResponse) processor.processMessage(bulk);

        assertEquals(OperationStatus.OK, resp.getStatus());
        assertEquals(List.of("a"), resp.getUpdatedIds(), "smallest id must be treated as an update");
        assertTrue(resp.getInsertedIds().isEmpty(), "must not insert a duplicate");
        assertEquals(3, cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).size());
        assertEquals("alpha2", readStatus(processor, "a"));
    }

    private String readStatus(OperationProcessor processor, String id) {
        final var req = new org.ccg.mpp.ops.req.FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        req.set_id(id);
        final var resp = (org.ccg.mpp.ops.resp.FindByIdResponse) processor.processMessage(req);
        return resp.getDocument().get("status").asJsonString().getValue();
    }

    @Test
    public void test_evict_field_index_all_types_removes_only_the_field() throws Exception {
        final var userCache = IocContainer.get(UserCache.class);
        final var token = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(userCache, "fieldIndexMap", token);
        final var collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        final Map<String, List<FieldIndexEntry<?>>> inner = new ConcurrentHashMap<>();
        inner.put("mixed" + Globals.COLL_IDENTIFIER_SEPARATOR + "Double", new ArrayList<>());
        inner.put("mixed" + Globals.COLL_IDENTIFIER_SEPARATOR + "String", new ArrayList<>());
        inner.put("other" + Globals.COLL_IDENTIFIER_SEPARATOR + "Double", new ArrayList<>());
        fieldIndexMap.put(collIdentifier, inner);

        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, "mixed");

        assertEquals(Set.of("other" + Globals.COLL_IDENTIFIER_SEPARATOR + "Double"), inner.keySet());
    }

    @Test
    public void test_evict_field_index_all_types_removes_empty_collection_entry() throws Exception {
        final var userCache = IocContainer.get(UserCache.class);
        final var token = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(userCache, "fieldIndexMap", token);
        final var collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        final Map<String, List<FieldIndexEntry<?>>> inner = new ConcurrentHashMap<>();
        inner.put("only" + Globals.COLL_IDENTIFIER_SEPARATOR + "Double", new ArrayList<>());
        fieldIndexMap.put(collIdentifier, inner);

        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, "only");

        assertFalse(fieldIndexMap.containsKey(collIdentifier));
    }

    @Test
    public void test_get_ids_from_index_returns_detached_snapshot() throws IOException, InterruptedException {
        addDoc("1", new JsonString("active"));
        enableIndex();
        final var operator = new FieldOperator(FieldOperatorType.EQUALS, "status", new JsonString("active"));
        final var first = cache.getIdsFromIndex(TestGlobals.PROJECT, TestGlobals.COLL, "status", operator, "active");
        first.add("injected");
        final var second = cache.getIdsFromIndex(TestGlobals.PROJECT, TestGlobals.COLL, "status", operator, "active");
        assertEquals(Set.of("1"), second);
    }
}
