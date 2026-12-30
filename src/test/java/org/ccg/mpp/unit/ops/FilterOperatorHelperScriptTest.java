package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.ccg.mpp.analyze.AnalyzeContext;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.FilterOperatorHelper;
import org.ccg.mpp.ops.PipelineContext;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.ScriptOperator;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FilterOperatorHelperScriptTest {
    @BeforeEach
    public void setUp() throws IOException, NoSuchFieldException, IllegalAccessException, InterruptedException {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    private static JsonObject document(String id, double price) {
        final var document = new JsonObject();
        document.add("_id", new JsonString(id));
        document.add("price", new JsonNumber(price));
        return document;
    }

    private static Stream<JsonObject> documents() {
        return Stream.of(document("1", 5), document("2", 15), document("3", 25));
    }

    @Test
    public void test_filters_by_predicate() throws IOException {
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final var operator = new ScriptOperator("export default (doc) => doc.price > 10;");
            final var results = FilterOperatorHelper
                    .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).toList();
            assertEquals(2, results.size());
            assertEquals("2", results.getFirst().get("_id").asJsonString().getValue());
        }
    }

    @Test
    public void test_truthy_non_boolean_is_accepted() throws IOException {
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final var operator = new ScriptOperator("export default (doc) => doc.price > 10 ? 'yes' : 0;");
            assertEquals(2, FilterOperatorHelper
                    .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count());
        }
    }

    @Test
    public void test_falsy_values_exclude() throws IOException {
        final var falsy = List.of("0", "''", "null", "undefined", "NaN", "false");
        for (final var value : falsy) {
            try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
                final var operator = new ScriptOperator("export default (doc) => " + value + ";");
                assertEquals(0, FilterOperatorHelper
                        .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count(),
                        value + " must be falsy");
            }
        }
    }

    @Test
    public void test_a_non_finite_predicate_result_is_decided_by_js_truthiness_not_a_refusal() throws IOException {
        for (final var value : List.of("1/0", "-1/0")) {
            try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
                final var operator = new ScriptOperator("export default (doc) => " + value + ";");
                assertEquals(3, FilterOperatorHelper
                        .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count(),
                        value + " is truthy in JavaScript, and FILTER never stores the value it tests");
            }
        }
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final var operator = new ScriptOperator("export default (doc) => NaN;");
            assertEquals(0, FilterOperatorHelper
                    .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count(),
                    "NaN is falsy in JavaScript");
        }
    }

    @Test
    public void test_truthy_values_include() throws IOException {
        final var truthy = List.of("1", "'x'", "true", "({})", "[]");
        for (final var value : truthy) {
            try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
                final var operator = new ScriptOperator("export default (doc) => " + value + ";");
                assertEquals(3, FilterOperatorHelper
                        .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count(),
                        value + " must be truthy");
            }
        }
    }

    @Test
    public void test_script_operator_is_not_index_resolvable() throws IOException {
        assertNull(FilterOperatorHelper.resolveIdsViaIndex(new ScriptOperator("export default (doc) => true;"),
                TestGlobals.PROJECT, TestGlobals.COLL, PipelineContext.withoutScripts()));
    }

    // A conjunction containing a script still resolves its other operands via index, so the whole
    // conjunction is disqualified from the index-only COUNT but not from index use in the FILTER itself.
    @Test
    public void test_conjunction_with_a_script_is_not_index_resolvable() throws IOException {
        final List<BaseOperator> operators = new ArrayList<>();
        operators.add(new FieldOperator(FieldOperatorType.EQUALS, "price", new JsonNumber(5)));
        operators.add(new ScriptOperator("export default (doc) => true;"));
        final var conjunction = new ConjunctionOperator(ConjunctionOperatorType.AND, operators);
        assertNull(FilterOperatorHelper.resolveIdsViaIndex(conjunction, TestGlobals.PROJECT, TestGlobals.COLL,
                PipelineContext.withoutScripts()));
    }

    @Test
    public void test_conjunction_combines_a_field_operator_and_a_script() throws IOException {
        seedCollection();
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final List<BaseOperator> operators = new ArrayList<>();
            operators.add(new FieldOperator(FieldOperatorType.GREATER_THAN, "price", new JsonNumber(10)));
            operators.add(new ScriptOperator("export default (doc) => doc.price < 20;"));
            final var conjunction = new ConjunctionOperator(ConjunctionOperatorType.AND, operators);
            final var results = FilterOperatorHelper
                    .processOperator(conjunction, null, TestGlobals.PROJECT, TestGlobals.COLL, context).toList();
            assertEquals(1, results.size());
            assertEquals("2", results.getFirst().get("_id").asJsonString().getValue());
        }
    }

    @Test
    public void test_script_scans_the_collection_when_there_is_no_upstream_stream() throws IOException {
        seedCollection();
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final var operator = new ScriptOperator("export default (doc) => doc.price > 10;");
            assertEquals(2, FilterOperatorHelper
                    .processOperator(operator, null, TestGlobals.PROJECT, TestGlobals.COLL, context).count());
        }
    }

    private void seedCollection() throws IOException {
        final var cache = IocContainer.get(Cache.class);
        final var adminCollectionEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        var position = 0;
        for (final var document : documents().toList()) {
            final var id = document.get("_id").asJsonString().getValue();
            final var entry = new DbEntry();
            entry.setProjectName(TestGlobals.PROJECT);
            entry.setCollectionName(TestGlobals.COLL);
            entry.setData(document);
            entry.set_id(id);
            TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
            cache.putAdminCollectionEntry(adminCollectionEntry,
                    new PkIndexEntry(TestGlobals.PROJECT, TestGlobals.COLL, id, position, 100, 0));
            position += 100;
        }
    }

    @Test
    public void test_analyze_records_script_invocations() throws IOException {
        final var analyze = new AnalyzeContext();
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, analyze)) {
            final var operator = new ScriptOperator("export default (doc) => true;");
            assertEquals(3, FilterOperatorHelper
                    .processOperator(operator, documents(), TestGlobals.PROJECT, TestGlobals.COLL, context).count());
            assertEquals(3, analyze.getScriptInvocations());
        }
    }

    @Test
    public void test_empty_stream_never_calls_the_script() throws IOException {
        try (var context = PipelineContext.of(0L, Long.MAX_VALUE, null)) {
            final var operator = new ScriptOperator("export default (doc) => { throw new Error('called'); };");
            assertEquals(0, FilterOperatorHelper
                    .processOperator(operator, Stream.of(), TestGlobals.PROJECT, TestGlobals.COLL, context).count());
        }
    }
}
