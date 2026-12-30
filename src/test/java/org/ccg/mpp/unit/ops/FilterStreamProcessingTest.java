package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.FilterOperatorHelper;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FilterStreamProcessingTest {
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
    public void test_process_operator_null_stream() throws IOException {
        FieldOperator fieldOp = new FieldOperator(FieldOperatorType.EQUALS, "field1", new JsonString("value1"));

        JsonObject testData = new JsonObject();
        testData.addProperty("field1", "value1");

        DbEntry testEntry = new DbEntry();
        testEntry.setProjectName(TestGlobals.PROJECT);
        testEntry.setCollectionName(TestGlobals.COLL);
        testEntry.setData(testData);
        testEntry.set_id("1");

        final var cache = IocContainer.get(Cache.class);
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, testEntry);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var adminCollPkIndexEntry = new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "1", 0, 100, 0);
        cache.putAdminCollectionEntry(adminCollectionEntry, adminCollPkIndexEntry);

        Stream<JsonObject> result = FilterOperatorHelper.processOperator(fieldOp, null, TestGlobals.PROJECT,
                TestGlobals.COLL);

        assertNotNull(result);
        List<JsonObject> resultList = result.toList();
        assertEquals(1, resultList.size());
        assertEquals("value1", resultList.getFirst().get("field1").asJsonString().getValue());
    }

    @Test
    public void test_process_conjunction_operator() throws IOException {
        List<BaseOperator> operators = new ArrayList<>();
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "name", new JsonString("test")));

        ConjunctionOperator conjunctionOp = new ConjunctionOperator(ConjunctionOperatorType.AND, operators);

        JsonObject testObj = new JsonObject();
        testObj.addProperty(Globals.PK_FIELD, "test");
        testObj.addProperty("name", "test");
        Stream<JsonObject> resultStream = Stream.of(testObj);

        Stream<JsonObject> result = FilterOperatorHelper.processOperator(conjunctionOp, resultStream,
                TestGlobals.PROJECT, TestGlobals.COLL);

        List<JsonObject> resultList = result.toList();
        assertFalse(resultList.isEmpty());
        assertEquals("test", resultList.getFirst().get("name").asJsonString().getValue());
    }

    @Test
    public void test_process_field_operator_with_valid_input() throws IOException {
        FieldOperator fieldOperator = new FieldOperator(FieldOperatorType.EQUALS, "field", new JsonString("value"));
        Stream<JsonObject> resultStream = Stream.of(new JsonObject());
        Stream<JsonObject> processedStream = FilterOperatorHelper.processOperator(fieldOperator, resultStream,
                TestGlobals.PROJECT, TestGlobals.COLL);
        assertNotNull(processedStream);
        assertFalse(processedStream.findAny().isPresent());
    }

    @Test
    public void test_handle_null_result_stream() throws IOException {
        ConjunctionOperator conjunctionOperator = new ConjunctionOperator(ConjunctionOperatorType.AND, List.of());
        FieldOperator fieldOperator = new FieldOperator(FieldOperatorType.EQUALS, "field", new JsonString("value"));

        Stream<JsonObject> processedConjunctionStream = FilterOperatorHelper.processOperator(conjunctionOperator, null,
                TestGlobals.PROJECT, TestGlobals.COLL);
        Stream<JsonObject> processedFieldStream = FilterOperatorHelper.processOperator(fieldOperator, null,
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertNotNull(processedConjunctionStream);
        assertNotNull(processedFieldStream);
    }

    @Test
    public void test_return_processed_stream_for_valid_inputs() throws IOException {
        ConjunctionOperator conjunctionOperator = new ConjunctionOperator(ConjunctionOperatorType.OR, List.of());
        Stream<JsonObject> resultStream = Stream.of(new JsonObject());
        Stream<JsonObject> processedStream = FilterOperatorHelper.processOperator(conjunctionOperator, resultStream,
                TestGlobals.PROJECT, TestGlobals.COLL);
        assertNotNull(processedStream);
        assertFalse(processedStream.findAny().isPresent());
    }

    @Test
    public void test_process_operator_with_valid_project_and_coll() throws IOException {
        ConjunctionOperator conjunctionOperator = new ConjunctionOperator(ConjunctionOperatorType.AND, List.of());
        Stream<JsonObject> resultStream = Stream.of(new JsonObject());

        Stream<JsonObject> processedStream = FilterOperatorHelper.processOperator(conjunctionOperator, resultStream,
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertNotNull(processedStream);
    }

    @Test
    public void test_handle_null_operator_parameter() {
        Stream<JsonObject> resultStream = Stream.of(new JsonObject());

        assertThrows(NullPointerException.class,
                () -> FilterOperatorHelper.processOperator(null, resultStream, TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_null_handling() {
        JsonObject testObj = new JsonObject();
        testObj.add("nullField", JsonNull.INSTANCE);

        FieldOperator operator = new FieldOperator(FieldOperatorType.EQUALS, "nullField", JsonNull.INSTANCE);
        BiPredicate<JsonObject, String> tester = FilterOperatorHelper.getTester(operator, FieldOperatorType.EQUALS);

        assertTrue(tester.test(testObj, "nullField"));

        testObj = new JsonObject();
        assertFalse(tester.test(testObj, "nonExistentField"));
    }

    @Test
    public void test_process_operator_with_json_array_value() throws IOException {
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("arr1"));
        obj.addProperty("color", "red");

        DbEntry entry = new DbEntry();
        entry.set_id("arr1");
        entry.setData(obj);
        entry.setProjectName(TestGlobals.PROJECT);
        entry.setCollectionName(TestGlobals.COLL);
        final var cache = IocContainer.get(Cache.class);
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.putAdminCollectionEntry(adminCollectionEntry,
                new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, "arr1", 0, 100, 0));

        JsonArray arr = new JsonArray();
        arr.add(new JsonString("red"));
        arr.add(new JsonString("blue"));
        FieldOperator op = new FieldOperator(FieldOperatorType.IN, "color", arr);

        List<JsonObject> result = FilterOperatorHelper.processOperator(op, null, TestGlobals.PROJECT, TestGlobals.COLL)
                .toList();

        assertFalse(result.isEmpty());
    }

    @Test
    public void test_process_operator_filters_existing_stream() throws IOException {
        JsonObject match = new JsonObject();
        match.add(Globals.PK_FIELD, new JsonString("match"));
        match.addProperty("role", "admin");
        JsonObject noMatch = new JsonObject();
        noMatch.add(Globals.PK_FIELD, new JsonString("nomatch"));
        noMatch.addProperty("role", "user");

        FieldOperator op = new FieldOperator(FieldOperatorType.EQUALS, "role", new JsonString("admin"));
        java.util.stream.Stream<JsonObject> existing = java.util.stream.Stream.of(match, noMatch);

        List<JsonObject> result = FilterOperatorHelper
                .processOperator(op, existing, TestGlobals.PROJECT, TestGlobals.COLL).toList();

        assertEquals(1, result.size());
        assertEquals("admin", result.getFirst().get("role").asJsonString().getValue());
    }

    private static JsonObject doc(String id, String role, String active) {
        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString(id));
        obj.addProperty("role", role);
        obj.addProperty("active", active);
        return obj;
    }

    private static Stream<JsonObject> incoming() {
        return Stream.of(doc("a", "admin", "yes"), doc("b", "admin", "no"), doc("c", "user", "yes"));
    }

    private static ConjunctionOperator twoChildren(ConjunctionOperatorType type) {
        final List<BaseOperator> operators = new ArrayList<>();
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "role", new JsonString("admin")));
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "active", new JsonString("yes")));
        return new ConjunctionOperator(type, operators);
    }

    private static List<String> idsOf(Stream<JsonObject> stream) {
        return stream.map(obj -> obj.get(Globals.PK_FIELD).asJsonString().getValue()).sorted().toList();
    }

    @Test
    public void test_and_conjunction_with_two_children_over_existing_stream() throws IOException {
        final var result = FilterOperatorHelper.processOperator(twoChildren(ConjunctionOperatorType.AND), incoming(),
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(List.of("a"), idsOf(result));
    }

    @Test
    public void test_or_conjunction_with_two_children_over_existing_stream() throws IOException {
        final var result = FilterOperatorHelper.processOperator(twoChildren(ConjunctionOperatorType.OR), incoming(),
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(List.of("a", "b", "c"), idsOf(result));
    }

    @Test
    public void test_xor_conjunction_with_two_children_over_existing_stream() throws IOException {
        final var result = FilterOperatorHelper.processOperator(twoChildren(ConjunctionOperatorType.XOR), incoming(),
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(List.of("b", "c"), idsOf(result));
    }

    @Test
    public void test_nand_conjunction_with_two_children_over_existing_stream() throws IOException {
        final var result = FilterOperatorHelper.processOperator(twoChildren(ConjunctionOperatorType.NAND), incoming(),
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(List.of("b", "c"), idsOf(result));
    }

    @Test
    public void test_nor_conjunction_with_two_children_over_existing_stream() throws IOException {
        final var result = FilterOperatorHelper.processOperator(twoChildren(ConjunctionOperatorType.NOR), incoming(),
                TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(List.of(), idsOf(result));
    }

    @Test
    public void test_nested_conjunction_with_two_children_over_existing_stream() throws IOException {
        final List<BaseOperator> outer = new ArrayList<>();
        outer.add(twoChildren(ConjunctionOperatorType.OR));
        outer.add(new FieldOperator(FieldOperatorType.EQUALS, "active", new JsonString("yes")));
        final var operator = new ConjunctionOperator(ConjunctionOperatorType.AND, outer);

        final var result = FilterOperatorHelper.processOperator(operator, incoming(), TestGlobals.PROJECT,
                TestGlobals.COLL);

        assertEquals(List.of("a", "c"), idsOf(result));
    }

    @Test
    public void test_three_children_conjunction_over_existing_stream() throws IOException {
        final List<BaseOperator> operators = new ArrayList<>();
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "role", new JsonString("admin")));
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "active", new JsonString("yes")));
        operators.add(new FieldOperator(FieldOperatorType.NOT_EQUALS, "role", new JsonString("user")));
        final var operator = new ConjunctionOperator(ConjunctionOperatorType.AND, operators);

        final var result = FilterOperatorHelper.processOperator(operator, incoming(), TestGlobals.PROJECT,
                TestGlobals.COLL);

        assertEquals(List.of("a"), idsOf(result));
    }
}
