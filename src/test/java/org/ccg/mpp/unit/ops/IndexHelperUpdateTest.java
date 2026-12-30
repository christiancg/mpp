package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.UserCache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IndexKind;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.custom_types.JsonTime;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.JsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class IndexHelperUpdateTest {
    @BeforeEach
    public void setUp() throws IOException, NoSuchFieldException, IllegalAccessException, InterruptedException {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    @Test
    public void test_updates_indexes_for_inserted_and_updated_entries() throws IOException, InterruptedException {
        String projectName = TestGlobals.PROJECT;
        String collName = TestGlobals.COLL;
        String fieldName = "testField";

        JsonObject obj1 = new JsonObject();
        obj1.addProperty(Globals.PK_FIELD, "1");
        obj1.addProperty(fieldName, 42);

        Cache cache = IocContainer.get(Cache.class);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var adminCollPkIndexEntry = new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "1", 0, 100, 0);
        cache.putAdminCollectionEntry(adminCollectionEntry, adminCollPkIndexEntry);
        final var dbEntry1 = DbEntry.fromJsonObject(projectName, collName, obj1);
        TestUtils.cacheEntry(cache, projectName, collName, dbEntry1);

        IndexHelper.createIndex(projectName, collName, fieldName);

        JsonObject obj2 = new JsonObject();
        obj2.addProperty(Globals.PK_FIELD, "2");
        obj2.addProperty(fieldName, 10);
        final var dbEntry2 = DbEntry.fromJsonObject(projectName, collName, obj2);
        TestUtils.cacheEntry(cache, projectName, collName, dbEntry2);
        obj1.addProperty(fieldName, 1);
        TestUtils.cacheEntry(cache, projectName, collName, dbEntry1);

        final var collEntry = cache.getAdminCollectionEntry(projectName, collName);
        collEntry.setIndexes(Set.of(fieldName));

        IndexHelper.bulkUpdateIndexes(projectName, collName, List.of(dbEntry2.get_id(), dbEntry1.get_id()));

        final var index = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Double.class);
        assertNotNull(index);
        assertEquals(2, index.size());
        final var entriesWith1AsValue = index.stream().filter(e -> e.getValue() == 1).toList();
        assertEquals(1, entriesWith1AsValue.size());
        final var entriesWith10AsValue = index.stream().filter(e -> e.getValue() == 10).toList();
        assertEquals(1, entriesWith10AsValue.size());
        final var entriesWith42AsValue = index.stream().filter(e -> e.getValue() == 42).toList();
        assertEquals(0, entriesWith42AsValue.size());
    }

    private DbEntry entryWith(String id, String field, JsonBaseElement value) {
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString(id));
        obj.add(field, value);
        DbEntry e = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj);
        e.set_id(id);
        return e;
    }

    private void setupCollection(Cache cache, DbEntry... entries) throws IOException {
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var pk = new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "x", 0, 100, 0);
        cache.putAdminCollectionEntry(adminCollectionEntry, pk);
        for (var entry : entries) {
            TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
        }
    }

    @Test
    public void test_update_indexes_string_field() throws InterruptedException, IOException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("s1", "tag", new JsonString("alpha"));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "tag");

        final var adminColl = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        adminColl.setIndexes(Set.of("tag"));

        DbEntry newEntry = entryWith("s2", "tag", new JsonString("beta"));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, newEntry);
        assertDoesNotThrow(() -> IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, newEntry.get_id()));
    }

    @Test
    public void test_update_indexes_boolean_field() throws InterruptedException, IOException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("b1", "active", JsonBoolean.of(true));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "active");

        final var adminColl = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        adminColl.setIndexes(Set.of("active"));

        DbEntry newEntry = entryWith("b2", "active", JsonBoolean.of(false));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, newEntry);
        assertDoesNotThrow(() -> IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, newEntry.get_id()));
    }

    @Test
    public void test_update_indexes_custom_type_field() throws Exception {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("ct1", "startTime", new JsonTime("#time(08:00:00)"));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "startTime");

        final var adminColl = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        adminColl.setIndexes(Set.of("startTime"));

        DbEntry newEntry = entryWith("ct2", "startTime", new JsonTime("#time(09:00:00)"));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, newEntry);
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, newEntry.get_id());

        final var index = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "startTime",
                JsonTime.class);
        assertNotNull(index);
        assertFalse(index.isEmpty());
    }

    @Test
    public void test_update_indexes_deleted_event_removes_entry() throws Exception {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("del1", "score", new JsonNumber(99));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "score");

        final var adminColl = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        adminColl.setIndexes(Set.of("score"));

        // Simulate a committed delete: the document is gone from the cache/primary-key index, so the
        // order-independent re-read sees it as absent and removes it from the index.
        TestUtils.uncacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, "del1");
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "del1");

        final var index = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "score",
                Double.class);
        assertTrue(index == null || index.stream().noneMatch(e -> e.getIds().contains("del1")));
    }

    @Test
    public void test_update_indexes_field_value_became_null_removes_scalar_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("b1", "active", JsonBoolean.of(true));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "active");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("active"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("b1", "active", JsonNull.INSTANCE));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "b1");

        final var boolIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "active",
                Boolean.class);
        assertTrue(boolIndex == null || boolIndex.stream().noneMatch(e -> e.getIds().contains("b1")));
    }

    private static JsonObject objectValue(int n) {
        final var val = new JsonObject();
        val.addProperty("n", n);
        return val;
    }

    private static JsonArray arrayValue() {
        return arrayValue("x");
    }

    private static JsonArray arrayValue(String item) {
        final var arr = new JsonArray();
        arr.add(item);
        return arr;
    }

    // Reads the persisted hash index straight from disk. The hash index cache follows the same
    // eventually-consistent path as the scalar index cache, so verification reads the file state.
    private static List<FieldIndexEntry<String>> readHashIndex(IndexKind kind) throws IOException {
        return IocContainer.get(FileSystem.class).readWholeHashIndexFile(TestGlobals.PROJECT, TestGlobals.COLL, "data",
                kind);
    }

    @Test
    public void test_update_indexes_object_value() throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("o1", "data", objectValue(1)));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("data"));

        DbEntry newEntry = entryWith("o2", "data", objectValue(2));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, newEntry);
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, newEntry.get_id());

        final var objIndex = readHashIndex(IndexKind.OBJECT);
        assertNotNull(objIndex);
        final var ids = objIndex.stream().flatMap(e -> e.getIds().stream())
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(ids.contains("o1"));
        assertTrue(ids.contains("o2"));
    }

    @Test
    public void test_update_indexes_moves_id_object_to_array() throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("m1", "data", objectValue(1)));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("data"));

        DbEntry changed = entryWith("m1", "data", arrayValue());
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, changed);
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, changed.get_id());

        final var objIndex = readHashIndex(IndexKind.OBJECT);
        assertTrue(objIndex == null || objIndex.stream().noneMatch(e -> e.getIds().contains("m1")));
        final var arrIndex = readHashIndex(IndexKind.ARRAY);
        assertNotNull(arrIndex);
        assertTrue(arrIndex.stream().anyMatch(e -> e.getIds().contains("m1")));
    }

    @Test
    public void test_update_indexes_deleted_removes_object_entry() throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("d1", "data", objectValue(7));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("data"));

        TestUtils.uncacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, "d1");
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "d1");

        final var objIndex = readHashIndex(IndexKind.OBJECT);
        assertTrue(objIndex == null || objIndex.stream().noneMatch(e -> e.getIds().contains("d1")));
    }

    @Test
    public void test_update_indexes_object_value_joins_existing_hash_entry() throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("o1", "data", objectValue(1)));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("data"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entryWith("o2", "data", objectValue(1)));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "o2");

        final var objIndex = readHashIndex(IndexKind.OBJECT);
        assertNotNull(objIndex);
        assertEquals(1, objIndex.size());
        assertEquals(Set.of("o1", "o2"), objIndex.getFirst().getIds());
    }

    @Test
    public void test_bulk_update_indexes_keeps_every_doc_sharing_a_new_array_value()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("a1", "data", arrayValue("seed")));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("data"));

        final var ids = List.of("a2", "a3", "a4");
        for (final var id : ids) {
            TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                    entryWith(id, "data", arrayValue("shared")));
        }
        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, ids);

        final var arrIndex = readHashIndex(IndexKind.ARRAY);
        assertNotNull(arrIndex);
        final var sharedHash = JsonUtils.hashElement(arrayValue("shared"));
        final var shared = arrIndex.stream().filter(e -> e.getValue().equals(sharedHash)).findFirst().orElseThrow();
        assertEquals(Set.of("a2", "a3", "a4"), shared.getIds());
    }

    @Test
    public void test_update_indexes_custom_value_changed_to_plain_string_removes_custom_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("ct1", "startTime", new JsonTime("#time(08:00:00)"));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "startTime");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("startTime"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("ct1", "startTime", new JsonString("not-a-time-anymore")));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "ct1");

        final var timeIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "startTime",
                JsonTime.class);
        assertTrue(timeIndex == null || timeIndex.stream().noneMatch(e -> e.getIds().contains("ct1")));

        final var stringIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL,
                "startTime", String.class);
        assertNotNull(stringIndex);
        assertTrue(stringIndex.stream().anyMatch(e -> e.getIds().contains("ct1")));
    }

    @Test
    public void test_update_indexes_new_doc_with_matching_existing_custom_value_joins_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("ct1", "startTime", new JsonTime("#time(08:00:00)"));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "startTime");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("startTime"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("ct2", "startTime", new JsonTime("#time(08:00:00)")));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "ct2");

        final var timeIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "startTime",
                JsonTime.class);
        assertNotNull(timeIndex);
        assertEquals(1, timeIndex.size());
        assertEquals(Set.of("ct1", "ct2"), timeIndex.getFirst().getIds());
    }

    @Test
    public void test_update_indexes_boolean_to_number_type_change_removes_boolean_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("b1", "active", JsonBoolean.of(true));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "active");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("active"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("b1", "active", new JsonNumber(1)));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "b1");

        final var boolIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "active",
                Boolean.class);
        assertTrue(boolIndex == null || boolIndex.stream().noneMatch(e -> e.getIds().contains("b1")));

        final var numberIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "active",
                Double.class);
        assertNotNull(numberIndex);
        assertTrue(numberIndex.stream().anyMatch(e -> e.getIds().contains("b1")));
    }

    @Test
    public void test_update_indexes_first_custom_value_for_field_creates_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("m1", "mixedField", new JsonNumber(5));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "mixedField");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("mixedField"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("m2", "mixedField", new JsonTime("#time(08:00:00)")));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "m2");

        final var timeIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "mixedField",
                JsonTime.class);
        assertNotNull(timeIndex);
        assertTrue(timeIndex.stream().anyMatch(e -> e.getIds().contains("m2")));
    }

    @Test
    public void test_update_indexes_first_boolean_value_for_field_creates_entry()
            throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        DbEntry entry = entryWith("m1", "mixedField2", new JsonTime("#time(08:00:00)"));
        setupCollection(cache, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "mixedField2");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("mixedField2"));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                entryWith("m2", "mixedField2", JsonBoolean.of(true)));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "m2");

        final var boolIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL,
                "mixedField2", Boolean.class);
        assertNotNull(boolIndex);
        assertTrue(boolIndex.stream().anyMatch(e -> e.getIds().contains("m2")));
    }

    @Test
    public void test_a_failed_index_write_still_evicts_the_cache() throws Exception {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("d1", "score", new JsonNumber(7)));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "score");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("score"));
        assertNotNull(
                cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "score", Number.class));

        final var fs = IocContainer.get(FileSystem.class);
        TestUtils.deleteFolder(
                new File(TestUtils.getDataPath(fs), TestGlobals.PROJECT + File.separator + TestGlobals.COLL));

        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entryWith("d1", "score", new JsonNumber(8)));
        assertThrows(IOException.class, () -> IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, "d1"));

        assertTrue(cachedIndexKeys().stream().noneMatch(key -> key.startsWith("score")),
                "a failed index write must still evict the cached index, or it stays mutated in the pessimistic"
                        + " direction and answers with a false negative until REINDEX");
    }

    private static Set<String> cachedIndexKeys() throws Exception {
        final var userCache = IocContainer.get(UserCache.class);
        final var byCollection = TestUtils.getPrivateField(userCache, "fieldIndexMap", Map.class);
        final var forCollection = byCollection
                .get(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL));
        return forCollection == null
                ? Set.of()
                : new HashSet<>(((Map<?, ?>) forCollection).keySet().stream().map(String::valueOf).toList());
    }

    private static void realSave(String id) {
        final var request = new org.ccg.mpp.ops.req.SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var obj = new org.ccg.mpp.ejson.elements.JsonObject();
        obj.add(Globals.PK_FIELD, new org.ccg.mpp.ejson.elements.JsonString(id));
        request.setDocument(obj);
        request.set_id(id);
        IocContainer.get(org.ccg.mpp.ops.OperationProcessor.class).processMessage(request);
    }

    @Test
    public void test_a_failed_bulk_insert_leaves_the_pk_index_searchable() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        for (final var id : List.of("a", "b", "d", "e")) {
            realSave(id);
        }
        cache.updatePageSizeInMemory(TestGlobals.PROJECT, TestGlobals.COLL, 0, 10_000_000);
        final var pageOne = new java.io.File(TestGlobals.PATH + java.io.File.separator + TestGlobals.PROJECT
                + java.io.File.separator + TestGlobals.COLL + java.io.File.separator + TestGlobals.COLL + "-1.dat");
        assertTrue(pageOne.mkdirs(), "the insert leg needs a target it cannot write to");

        final var request = new org.ccg.mpp.ops.req.BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var update = new org.ccg.mpp.ejson.elements.JsonObject();
        update.add(Globals.PK_FIELD, new org.ccg.mpp.ejson.elements.JsonString("a"));
        update.addProperty("changed", true);
        final var insert = new org.ccg.mpp.ejson.elements.JsonObject();
        insert.add(Globals.PK_FIELD, new org.ccg.mpp.ejson.elements.JsonString("c"));
        request.setDocuments(List.of(update, insert));

        assertThrows(Exception.class, () -> org.ccg.mpp.ops.SaveOperationHelper.executeBulkSave(request));

        final var pkIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        for (final var id : List.of("a", "b", "d", "e")) {
            assertTrue(java.util.Collections.binarySearch(pkIndex, id) >= 0,
                    "an unsorted primary-key index reports an existing id as missing, and the next save of that id inserts"
                            + " a second copy of the document: " + id + " was not found in "
                            + pkIndex.stream().map(org.ccg.mpp.data.PkIndexEntry::getValue).toList());
        }
    }
}
