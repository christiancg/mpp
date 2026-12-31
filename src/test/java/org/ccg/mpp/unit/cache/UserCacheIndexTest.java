package org.ccg.mpp.unit.cache;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.UserCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IndexKind;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.custom_types.JsonTime;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.VacuumedPage;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class UserCacheIndexTest {
    // Mockito mocks skip field initializers, so the real getIdsFromIndex (called via thenCallRealMethod)
    // would see a null index lock. Inject a real ResourceLocking so the read lock can be acquired.
    private static void injectRealLocking(UserCache mock) {
        try {
            final var rlField = UserCache.class.getDeclaredField("rl");
            rlField.setAccessible(true);
            rlField.set(mock, new ResourceLocking());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    @BeforeEach
    public void setUp() throws NoSuchFieldException, IllegalAccessException, IOException {
        TestUtils.standardInitialSetup();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    @Test
    public void test_retrieving_field_index_loads_data()
            throws IOException, NoSuchFieldException, IllegalAccessException {
        FileSystem fsMock = mock(FileSystem.class);
        UserCache cache = new UserCache();
        Field fsField = UserCache.class.getDeclaredField("fs");
        fsField.setAccessible(true);
        fsField.set(cache, fsMock);

        String projectName = "test_db";
        String collName = "test_coll";
        String fieldName = "test_field";

        List<FieldIndexEntry<Double>> fieldIndexEntries = new ArrayList<>();
        fieldIndexEntries.add(new FieldIndexEntry<>(projectName, collName, 1.5, new HashSet<>(List.of("1", "2"))));

        when(fsMock.readWholeFieldIndexFiles(projectName, collName, fieldName, Double.class))
                .thenReturn(fieldIndexEntries);

        List<FieldIndexEntry<Double>> result = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName,
                Double.class);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(1.5, result.getFirst().getValue());
    }

    @Test
    public void test_returns_primary_key_index_from_cache()
            throws IOException, NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        String projectName = "testProject";
        String collName = "testColl";
        String collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        List<PkIndexEntry> expectedPkIndex = List.of(new PkIndexEntry(projectName, collName, "value1", 0, 10, 0));
        final var type = new ReflectionUtils.TypeToken<Map<String, List<PkIndexEntry>>>() {
        };
        final var pkIndexMap = TestUtils.getPrivateField(cache, "pkIndexMap", type);
        pkIndexMap.put(collIdentifier, expectedPkIndex);

        List<PkIndexEntry> actualPkIndex = cache.getPkIndexAndLoadIfNecessary(projectName, collName);

        assertEquals(expectedPkIndex, actualPkIndex);
    }

    @Test
    public void test_reposition_after_vacuum() throws NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        String projectName = "testProject";
        String collName = "testColl";
        final var before = new PkIndexEntry(projectName, collName, "a", 0, 10, 0);
        final var removed = new PkIndexEntry(projectName, collName, "b", 10, 10, 0);
        final var after = new PkIndexEntry(projectName, collName, "c", 20, 10, 0);
        final var otherPage = new PkIndexEntry(projectName, collName, "d", 20, 10, 1);
        final var type = new ReflectionUtils.TypeToken<Map<String, List<PkIndexEntry>>>() {
        };
        TestUtils.getPrivateField(cache, "pkIndexMap", type).put(Cache.getCollectionIdentifier(projectName, collName),
                new ArrayList<>(List.of(before, removed, after, otherPage)));

        cache.repositionAfterVacuum(new VacuumedPage(projectName, collName, 0, Map.of("c",
                new VacuumedPage.Move(20, 10), "d", new VacuumedPage.Move(20, 10), "b", new VacuumedPage.Move(99, 0))));

        assertEquals(0, before.getPosition(), "a row the vacuum did not move is untouched");
        assertEquals(10, removed.getPosition(), "a move from another position is not this row's");
        assertEquals(10, after.getPosition(), "a row the vacuum moved takes its new position");
        assertEquals(20, otherPage.getPosition(), "a row on a different page is untouched");
    }

    @Test
    public void test_reposition_after_vacuum_uncached_is_noop() {
        UserCache cache = new UserCache();
        assertDoesNotThrow(() -> cache.repositionAfterVacuum(new VacuumedPage("noProject", "noColl", 0, Map.of())));
    }

    @Test
    public void test_returns_list_when_index_loaded() throws IOException, NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        String projectName = "testProject";
        String collName = "testCollection";
        String fieldName = "testField";
        Class<String> indexType = String.class;
        String collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        String indexIdentifier = Cache.getIndexIdentifier(fieldName, indexType);

        FieldIndexEntry<String> entry = new FieldIndexEntry<>(projectName, collName, "value", Set.of("id1", "id2"));
        Map<String, List<FieldIndexEntry<?>>> indexMap = new ConcurrentHashMap<>();
        indexMap.put(indexIdentifier, List.of(entry));

        final var type = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(cache, "fieldIndexMap", type);
        fieldIndexMap.put(collIdentifier, indexMap);

        List<FieldIndexEntry<String>> result = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName,
                indexType);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("value", result.getFirst().getValue());
    }

    @Test
    public void test_handles_empty_or_null_field_index_map()
            throws IOException, NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        FileSystem fsMock = mock(FileSystem.class);
        Field fsField = cache.getClass().getDeclaredField("fs");
        fsField.setAccessible(true);
        fsField.set(cache, fsMock);

        String projectName = "testProject";
        String collName = "testCollection";
        String fieldName = "testField";
        Class<String> indexType = String.class;

        when(fsMock.readWholeFieldIndexFiles(projectName, collName, fieldName, indexType)).thenReturn(null);

        List<FieldIndexEntry<String>> result = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName,
                indexType);

        assertNull(result);
    }

    @Test
    public void test_getFieldIndex_suffix_collision_loads_from_disk()
            throws IOException, NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        FileSystem fsMock = mock(FileSystem.class);
        Field fsField = UserCache.class.getDeclaredField("fs");
        fsField.setAccessible(true);
        fsField.set(cache, fsMock);

        String projectName = "testProject";
        String collName = "testCollection";
        String collIdentifier = Cache.getCollectionIdentifier(projectName, collName);

        Map<String, List<FieldIndexEntry<?>>> innerMap = new ConcurrentHashMap<>();
        innerMap.put(Cache.getIndexIdentifier("ba", String.class),
                List.of(new FieldIndexEntry<>(projectName, collName, "x", Set.of("id99"))));
        final var type = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        TestUtils.getPrivateField(cache, "fieldIndexMap", type).put(collIdentifier, innerMap);

        List<FieldIndexEntry<String>> diskEntries = List
                .of(new FieldIndexEntry<>(projectName, collName, "hello", Set.of("id1")));
        when(fsMock.readWholeFieldIndexFiles(projectName, collName, "a", String.class)).thenReturn(diskEntries);

        List<FieldIndexEntry<String>> result = cache.getFieldIndexAndLoadIfNecessary(projectName, collName, "a",
                String.class);

        verify(fsMock).readWholeFieldIndexFiles(projectName, collName, "a", String.class);
        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("hello", result.getFirst().getValue());
    }

    @Test
    public void test_getHashIndex_suffix_collision_loads_from_disk()
            throws IOException, NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        FileSystem fsMock = mock(FileSystem.class);
        Field fsField = UserCache.class.getDeclaredField("fs");
        fsField.setAccessible(true);
        fsField.set(cache, fsMock);

        String projectName = "testProject";
        String collName = "testCollection";
        String collIdentifier = Cache.getCollectionIdentifier(projectName, collName);

        Map<String, List<FieldIndexEntry<?>>> innerMap = new ConcurrentHashMap<>();
        innerMap.put(Cache.getIndexIdentifier("ba", IndexKind.OBJECT.label()),
                List.of(new FieldIndexEntry<>(projectName, collName, "deadbeef", Set.of("id99"))));
        final var type = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        TestUtils.getPrivateField(cache, "fieldIndexMap", type).put(collIdentifier, innerMap);

        List<FieldIndexEntry<String>> diskEntries = List
                .of(new FieldIndexEntry<>(projectName, collName, "cafebabe", Set.of("id1")));
        when(fsMock.readWholeHashIndexFile(projectName, collName, "a", IndexKind.OBJECT)).thenReturn(diskEntries);

        List<FieldIndexEntry<String>> result = cache.getHashIndexAndLoadIfNecessary(projectName, collName, "a",
                IndexKind.OBJECT);

        verify(fsMock).readWholeHashIndexFile(projectName, collName, "a", IndexKind.OBJECT);
        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("cafebabe", result.getFirst().getValue());
    }

    @Test
    public void test_returns_true_when_field_index_present() throws NoSuchFieldException, IllegalAccessException {
        UserCache cache = new UserCache();
        String projectName = "testProject";
        String collName = "testColl";
        String fieldName = "testField";
        String collIdentifier = Cache.getCollectionIdentifier(projectName, collName);

        Map<String, List<FieldIndexEntry<?>>> fieldIndexes = new HashMap<>();
        fieldIndexes.put(fieldName, new ArrayList<>());

        final var type = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(cache, "fieldIndexMap", type);

        fieldIndexMap.put(collIdentifier, fieldIndexes);

        boolean result = cache.hasLoadedIndex(projectName, collName, fieldName);

        assertTrue(result);
    }

    @Test
    public void test_has_loaded_index_matches_the_type_qualified_key() throws Exception {
        final var cache = new UserCache();
        final var type = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(cache, "fieldIndexMap", type);
        fieldIndexMap.put(Cache.getCollectionIdentifier("testProject", "testColl"),
                new HashMap<>(Map.of("score|Double", new ArrayList<>())));

        assertTrue(cache.hasLoadedIndex("testProject", "testColl", "score"),
                "the cache keys a field index per value type, so a bare field name never matched");
        assertFalse(cache.hasLoadedIndex("testProject", "testColl", "other"));
    }

    @Test
    public void test_returns_false_when_field_index_map_empty() {
        UserCache cache = new UserCache();
        String projectName = "testProject";
        String collName = "testColl";
        String fieldName = "testField";

        boolean result = cache.hasLoadedIndex(projectName, collName, fieldName);

        assertFalse(result);
    }

    @Test
    public void test_get_ids_from_index_with_custom_type() throws IOException {
        var cache = mock(UserCache.class);
        injectRealLocking(cache);
        var projectName = "db";
        var collName = "coll";
        var fieldName = "time";
        var timeValue = new JsonTime("#time(10:00:00)");
        var operator = new FieldOperator(FieldOperatorType.EQUALS, fieldName, timeValue);
        List<FieldIndexEntry<Object>> idx = List
                .of(new FieldIndexEntry<>(projectName, collName, timeValue, Set.of("id1")));
        when(cache.getFieldIndexAndLoadIfNecessary(eq(projectName), eq(collName), eq(fieldName), any()))
                .thenReturn(idx);
        when(cache.getIdsFromIndex(projectName, collName, fieldName, operator, (Object) timeValue))
                .thenCallRealMethod();

        var result = cache.getIdsFromIndex(projectName, collName, fieldName, operator, (Object) timeValue);

        assertNotNull(result);
        assertTrue(result.contains("id1"));
    }

    @Test
    public void test_get_ids_from_index_with_json_array_of_strings() throws IOException {
        var cache = mock(UserCache.class);
        injectRealLocking(cache);
        var projectName = "db";
        var collName = "coll";
        var fieldName = "tag";
        var arr = new JsonArray();
        arr.add(new JsonString("alpha"));
        arr.add(new JsonString("beta"));
        var operator = new FieldOperator(FieldOperatorType.IN, fieldName, arr);
        var idx = List.of(new FieldIndexEntry<>(projectName, collName, "alpha", Set.of("id1")),
                new FieldIndexEntry<>(projectName, collName, "gamma", Set.of("id2")));
        when(cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, String.class)).thenReturn(idx);
        when(cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr)).thenCallRealMethod();

        var result = cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr);

        assertNotNull(result);
        assertTrue(result.contains("id1"));
        assertFalse(result.contains("id2"));
    }

    @Test
    public void test_get_ids_from_index_with_json_array_of_numbers() throws IOException {
        var cache = mock(UserCache.class);
        injectRealLocking(cache);
        var projectName = "db";
        var collName = "coll";
        var fieldName = "score";
        var arr = new JsonArray();
        arr.add(new JsonNumber(10.0));
        arr.add(new JsonNumber(20.0));
        var operator = new FieldOperator(FieldOperatorType.IN, fieldName, arr);
        List<FieldIndexEntry<Number>> idx = List.of(new FieldIndexEntry<>(projectName, collName, 10.0, Set.of("id1")),
                new FieldIndexEntry<>(projectName, collName, 30.0, Set.of("id2")));
        when(cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Number.class)).thenReturn(idx);
        when(cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr)).thenCallRealMethod();

        var result = cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr);

        assertNotNull(result);
        assertTrue(result.contains("id1"));
        assertFalse(result.contains("id2"));
    }

    @Test
    public void test_get_ids_from_index_with_json_array_of_booleans() throws IOException {
        var cache = mock(UserCache.class);
        injectRealLocking(cache);
        var projectName = "db";
        var collName = "coll";
        var fieldName = "active";
        var arr = new JsonArray();
        arr.add(JsonBoolean.of(true));
        var operator = new FieldOperator(FieldOperatorType.IN, fieldName, arr);
        var idx = List.of(new FieldIndexEntry<>(projectName, collName, false, Set.of("id2")),
                new FieldIndexEntry<>(projectName, collName, true, Set.of("id1")));
        when(cache.getFieldIndexAndLoadIfNecessary(projectName, collName, fieldName, Boolean.class)).thenReturn(idx);
        when(cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr)).thenCallRealMethod();

        var result = cache.getIdsFromIndex(projectName, collName, fieldName, operator, arr);

        assertNotNull(result);
        assertTrue(result.contains("id1"));
        assertFalse(result.contains("id2"));
    }

    @Test
    public void test_get_ids_from_index_with_json_array_non_primitive_returns_null() throws IOException {
        var cache = new UserCache();
        var arr = new JsonArray();
        JsonObject nested = new JsonObject();
        nested.addProperty("key", "value");
        arr.add(nested);
        var operator = new FieldOperator(FieldOperatorType.IN, "field", arr);

        var result = cache.getIdsFromIndex("project", "coll", "field", operator, arr);

        assertNull(result);
    }

    @Test
    public void test_listCacheableResources_includes_pk_and_field_indexes() throws Exception {
        UserCache cache = IocContainer.get(UserCache.class);
        final var pkType = new ReflectionUtils.TypeToken<Map<String, List<PkIndexEntry>>>() {
        };
        final var pkIndexMap = TestUtils.getPrivateField(cache, "pkIndexMap", pkType);
        pkIndexMap.put(Cache.getCollectionIdentifier("project1", "c1"),
                List.of(new PkIndexEntry("project1", "c1", "id1", 0, 1, 0)));
        final var fieldType = new ReflectionUtils.TypeToken<Map<String, Map<String, List<FieldIndexEntry<?>>>>>() {
        };
        final var fieldIndexMap = TestUtils.getPrivateField(cache, "fieldIndexMap", fieldType);
        final Map<String, List<FieldIndexEntry<?>>> indexes = new ConcurrentHashMap<>();
        indexes.put("f|String", List.of(new FieldIndexEntry<>("project1", "c1", "v", Set.of("id1"))));
        fieldIndexMap.put(Cache.getCollectionIdentifier("project1", "c1"), indexes);
        final var resources = cache.listCachedItems();
        assertTrue(resources.stream().anyMatch(r -> r.kind() == org.ccg.mpp.cache.AccessKind.PK_INDEX));
        assertTrue(resources.stream().anyMatch(r -> r.kind() == org.ccg.mpp.cache.AccessKind.FIELD_INDEX));
    }

    private static void injectPkIndex(UserCache cache, String collIdentifier, List<PkIndexEntry> entries)
            throws NoSuchFieldException, IllegalAccessException {
        final var type = new ReflectionUtils.TypeToken<Map<String, List<PkIndexEntry>>>() {
        };
        final var pkIndexMap = TestUtils.getPrivateField(cache, "pkIndexMap", type);
        pkIndexMap.put(collIdentifier, new ArrayList<>(entries));
    }

    @Test
    public void test_getEntriesByIds_skips_ids_not_in_pk_index() throws Exception {
        UserCache cache = new UserCache();
        FileSystem fsMock = mock(FileSystem.class);
        TestUtils.setPrivateField(cache, "fs", fsMock);

        final var collIdentifier = Cache.getCollectionIdentifier("userProject", "c1");
        injectPkIndex(cache, collIdentifier, List.of(new PkIndexEntry("userProject", "c1", "id1", 0, 50, 0)));

        final var result = cache.getEntriesByIds("userProject", "c1", Set.of("missing"));

        assertTrue(result.isEmpty());
        verify(fsMock, never()).getByIndexEntries(anyList());
    }

    @Test
    public void test_getEntriesByIds_returns_detached_pk_copy() throws Exception {
        UserCache cache = new UserCache();
        FileSystem fsMock = mock(FileSystem.class);
        TestUtils.setPrivateField(cache, "fs", fsMock);

        final var collIdentifier = Cache.getCollectionIdentifier("userProject", "c1");
        final var livePk = new PkIndexEntry("userProject", "c1", "id1", 100L, 50, 0);
        injectPkIndex(cache, collIdentifier, List.of(livePk));

        final var readObj = new JsonObject();
        readObj.addProperty(Globals.PK_FIELD, "id1");
        when(fsMock.getByIndexEntries(anyList()))
                .thenReturn(List.of(DbEntry.fromJsonObject("userProject", "c1", readObj)));

        final var captor = org.mockito.ArgumentCaptor.forClass(List.class);

        cache.getEntriesByIds("userProject", "c1", Set.of("id1"));

        //noinspection unchecked
        verify(fsMock).getByIndexEntries(captor.capture());
        //noinspection unchecked
        final List<PkIndexEntry> requested = captor.getValue();
        assertEquals(1, requested.size());
        assertNotSame(livePk, requested.getFirst());
        assertEquals(100L, requested.getFirst().getPosition());

        livePk.setPosition(50L);
        assertEquals(100L, requested.getFirst().getPosition());
    }
}
