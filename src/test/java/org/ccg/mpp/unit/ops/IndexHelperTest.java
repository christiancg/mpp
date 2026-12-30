package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IndexKind;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.custom_types.JsonGeo;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class IndexHelperTest {
    private static final String LOC_FIELD = "loc";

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
    public void test_create_index_with_primitive_values() throws Exception {
        String projectName = TestGlobals.PROJECT;
        String collName = TestGlobals.COLL;
        String fieldName = "testField";

        JsonObject obj1 = new JsonObject();
        obj1.addProperty(Globals.PK_FIELD, "1");
        obj1.addProperty(fieldName, 42);

        JsonObject obj2 = new JsonObject();
        obj2.addProperty(Globals.PK_FIELD, "2");
        obj2.addProperty(fieldName, "test");

        JsonObject obj3 = new JsonObject();
        obj3.addProperty(Globals.PK_FIELD, "3");
        obj3.addProperty(fieldName, true);

        Cache cache = IocContainer.get(Cache.class);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var adminCollPkIndexEntry = new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "1", 0, 100, 0);
        cache.putAdminCollectionEntry(adminCollectionEntry, adminCollPkIndexEntry);
        TestUtils.cacheEntry(cache, projectName, collName, DbEntry.fromJsonObject(projectName, collName, obj1));
        TestUtils.cacheEntry(cache, projectName, collName, DbEntry.fromJsonObject(projectName, collName, obj2));
        TestUtils.cacheEntry(cache, projectName, collName, DbEntry.fromJsonObject(projectName, collName, obj3));

        IndexHelper.createIndex(projectName, collName, fieldName);
        final var index = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Double.class);

        assertNotNull(index);
        assertEquals(1, index.size());
        final var first = index.stream().findFirst();
        assertTrue(first.isPresent());
        assertTrue(first.get().getIds().contains("1"));
    }

    @Test
    public void test_create_index_with_null_values() throws Exception {
        String projectName = TestGlobals.PROJECT;
        String collName = TestGlobals.COLL;
        String fieldName = "testField";

        JsonObject obj1 = new JsonObject();
        obj1.addProperty(Globals.PK_FIELD, "1");
        obj1.addProperty(fieldName, 42);

        JsonObject obj2 = new JsonObject();
        obj2.addProperty(Globals.PK_FIELD, "2");
        obj2.add(fieldName, JsonNull.INSTANCE);

        Cache cache = IocContainer.get(Cache.class);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var adminCollPkIndexEntry = new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "1", 0, 100, 0);
        cache.putAdminCollectionEntry(adminCollectionEntry, adminCollPkIndexEntry);
        TestUtils.cacheEntry(cache, projectName, collName, DbEntry.fromJsonObject(projectName, collName, obj1));
        TestUtils.cacheEntry(cache, projectName, collName, DbEntry.fromJsonObject(projectName, collName, obj2));

        IndexHelper.createIndex(projectName, collName, fieldName);
        final var index = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Double.class);

        assertNotNull(index);
        assertEquals(1, index.size());
        final var first = index.stream().findFirst();
        assertTrue(first.isPresent());
        assertTrue(first.get().getIds().contains("1"));
    }

    @Test
    public void test_drop_index_success() throws IOException, InterruptedException {
        String projectName = TestGlobals.PROJECT;
        String collName = TestGlobals.COLL;
        String fieldName = "testField";
        IndexHelper.createIndex(projectName, collName, fieldName);
        IndexHelper.dropIndex(projectName, collName, fieldName);
        Cache cache = IocContainer.get(Cache.class);
        final var index = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Double.class);
        assertNull(index);
    }

    @Test
    public void test_drop_index_nonexistent_collection() throws InterruptedException {
        String projectName = TestGlobals.PROJECT;
        String collName = "nonExistentColl";
        String fieldName = "testField";
        final var result = IndexHelper.dropIndex(projectName, collName, fieldName);
        assertFalse(result);
    }

    @Test
    public void test_drop_index_existent_collection_but_no_index() throws InterruptedException {
        String projectName = TestGlobals.PROJECT;
        String collName = TestGlobals.COLL;
        String fieldName = "testField";
        final var result = IndexHelper.dropIndex(projectName, collName, fieldName);
        assertTrue(result);
    }

    private DbEntry entryWith(String id, JsonBaseElement value) {
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString(id));
        obj.add("data", value);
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

    private static JsonObject objectValue(int n) {
        final var val = new JsonObject();
        val.addProperty("n", n);
        return val;
    }

    private static JsonArray arrayValue() {
        final var arr = new JsonArray();
        for (final var item : new String[]{"x", "y"}) {
            arr.add(item);
        }
        return arr;
    }

    // Reads the persisted hash index straight from disk. The hash index cache follows the same
    // eventually-consistent path as the scalar index cache, so verification reads the file state.
    private static List<FieldIndexEntry<String>> readHashIndex(IndexKind kind) throws IOException {
        return IocContainer.get(FileSystem.class).readWholeHashIndexFile(TestGlobals.PROJECT, TestGlobals.COLL, "data",
                kind);
    }

    @Test
    public void test_create_index_with_object_and_array_values() throws IOException, InterruptedException {
        Cache cache = IocContainer.get(Cache.class);
        setupCollection(cache, entryWith("o1", objectValue(1)), entryWith("o2", objectValue(1)),
                entryWith("o3", objectValue(2)), entryWith("a1", arrayValue()),
                entryWith("s1", new JsonString("scalar")));
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "data");

        final var objIndex = readHashIndex(IndexKind.OBJECT);
        assertNotNull(objIndex);
        assertEquals(2, objIndex.size());
        final var objIds = objIndex.stream().flatMap(e -> e.getIds().stream())
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("o1", "o2", "o3"), objIds);

        final var arrIndex = readHashIndex(IndexKind.ARRAY);
        assertNotNull(arrIndex);
        assertEquals(1, arrIndex.size());
        assertTrue(arrIndex.getFirst().getIds().contains("a1"));

        final var stringIndex = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, "data",
                String.class);
        assertNotNull(stringIndex);
    }

    private static DbEntry scriptWritten(String id, String value) {
        final var scriptValue = new JsObject();
        scriptValue.set(Globals.PK_FIELD, new JsString(id));
        scriptValue.set(LOC_FIELD, new JsString(value));
        final var document = (JsonObject) EJsonInterop.toHostEjson(scriptValue);
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document);
        entry.set_id(id);
        return entry;
    }

    private static void cacheAndIndex(DbEntry entry) throws IOException, InterruptedException {
        final var cache = IocContainer.get(Cache.class);
        cache.putAdminCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL),
                new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, entry.get_id(), 0, 100, 0));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, LOC_FIELD);
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of(LOC_FIELD));
        IndexHelper.updateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, entry.get_id());
    }

    @Test
    public void test_a_promoted_custom_value_is_indexed_in_its_custom_family()
            throws IOException, InterruptedException {
        cacheAndIndex(scriptWritten("g1", "#geo(3.0,4.0)"));

        final var cache = IocContainer.get(Cache.class);
        final var geoFamily = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, LOC_FIELD,
                JsonGeo.class);
        final var stringFamily = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, LOC_FIELD,
                String.class);

        assertNotNull(geoFamily);
        assertTrue(geoFamily.stream().anyMatch(entry -> entry.getIds().contains("g1")),
                "a script-written geo value belongs in the geo family, not the string family");
        assertTrue(stringFamily == null || stringFamily.stream().noneMatch(entry -> entry.getIds().contains("g1")));
    }

    @Test
    public void test_an_ordinary_string_stays_in_the_string_family() throws IOException, InterruptedException {
        cacheAndIndex(scriptWritten("s1", "plain"));

        final var cache = IocContainer.get(Cache.class);
        final var stringFamily = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, LOC_FIELD,
                String.class);

        assertNotNull(stringFamily);
        assertTrue(stringFamily.stream().anyMatch(entry -> entry.getIds().contains("s1")));
    }
}
