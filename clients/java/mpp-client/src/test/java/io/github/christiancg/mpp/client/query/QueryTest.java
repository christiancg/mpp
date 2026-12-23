package io.github.christiancg.mpp.client.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.AnalyzeResult;
import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.DocumentCodec;
import io.github.christiancg.mpp.client.internal.Json;
import io.github.christiancg.mpp.client.internal.PipelineEncoder;
import io.github.christiancg.mpp.client.internal.PipelineStep;
import io.github.christiancg.mpp.client.internal.QueryTarget;
import io.github.christiancg.mpp.client.values.CustomType;
import io.github.christiancg.mpp.client.values.GeoDistanceComparator;
import io.github.christiancg.mpp.client.values.GeoPoint;
import io.github.christiancg.mpp.client.values.Vector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

public class QueryTest {
    private static final class Target implements QueryTarget<Document> {
        final List<List<PipelineStep>> runs = new ArrayList<>();

        @Override
        public DocumentCodec<Document> codec() {
            return DocumentCodec.identity();
        }

        @Override
        public List<Document> aggregate(List<PipelineStep> steps, boolean dirtyRead) {
            runs.add(steps);
            return List.of(Document.of("count", 7));
        }

        @Override
        public AnalyzeResult analyze(List<PipelineStep> steps, boolean dirtyRead) {
            return new AnalyzeResult(List.of(), Document.empty());
        }
    }

    @Test
    public void test_queries_are_immutable_and_branch_independently() {
        final var base = new Query<>(new Target()).filter(Filters.field("a").eq(1));
        final var limited = base.limit(5);
        final var sorted = base.sort("a", Order.ASC);
        assertEquals(1, base.steps().size());
        assertEquals(2, limited.steps().size());
        assertInstanceOf(PipelineStep.SortStep.class, sorted.steps().get(1));
        assertFalse(base.isDirtyRead());
        assertTrue(base.dirtyRead().isDirtyRead());
    }

    @Test
    public void test_count_appends_exactly_one_count_step() {
        final var target = new Target();
        assertEquals(7, new Query<>(target).filter(Filters.field("a").eq(1)).count());
        assertEquals(2, target.runs.get(0).size());
        assertInstanceOf(PipelineStep.CountStep.class, target.runs.get(0).get(1));
    }

    @Test
    public void test_invalid_steps_are_refused_before_sending() {
        final var query = new Query<>(new Target());
        assertThrows(IllegalArgumentException.class, () -> query.limit(0));
        assertThrows(IllegalArgumentException.class, () -> query.skip(-1));
        assertThrows(IllegalArgumentException.class, query::map);
        assertEquals(1, query.skip(0).steps().size());
    }

    @Test
    public void test_raw_steps_append_in_order_and_encode_verbatim() {
        final var first = Document.of("type", "SORT", "fieldName", "a", "ascending", false);
        final var second = Document.of("type", "LIMIT", "limit", 3);
        final var query = new Query<>(new Target()).filter(Filters.field("a").eq(1)).raw(first, second);
        assertEquals(3, query.steps().size());
        assertInstanceOf(PipelineStep.FilterStep.class, query.steps().get(0));
        assertEquals(new PipelineStep.RawStep(first), query.steps().get(1));
        assertEquals(new PipelineStep.RawStep(second), query.steps().get(2));
        final var encoded = new PipelineEncoder(Json.defaults()).steps(query.steps());
        assertEquals("{\"type\":\"SORT\",\"fieldName\":\"a\",\"ascending\":false}", encoded.get(1).toString());
        assertEquals("{\"type\":\"LIMIT\",\"limit\":3}", encoded.get(2).toString());
    }

    @Test
    public void test_raw_without_steps_leaves_the_query_unchanged() {
        final var query = new Query<>(new Target()).limit(2);
        assertEquals(query.steps(), query.raw().steps());
    }

    @Test
    public void test_raw_refuses_a_null_step_or_one_without_a_string_type() {
        final var query = new Query<>(new Target());
        assertThrows(IllegalArgumentException.class, () -> query.raw((Document) null));
        assertThrows(IllegalArgumentException.class, () -> query.raw(Document.of("limit", 1)));
        assertThrows(IllegalArgumentException.class, () -> query.raw(Document.of("type", 5)));
    }

    @Test
    public void test_filter_and_operation_validation() {
        assertThrows(IllegalArgumentException.class, () -> Filters.within("f", GeoPoint.of(0, 0), GeoPoint.of(1, 1)));
        assertThrows(IllegalArgumentException.class, () -> Filters.nearest("f", Vector.of(1), 0));
        assertThrows(IllegalArgumentException.class,
                () -> Filters.distance("f", GeoPoint.of(0, 0), GeoDistanceComparator.EQUALS, -1));
        assertThrows(IllegalArgumentException.class,
                () -> Filters.distance("f", GeoPoint.of(0, 0), GeoDistanceComparator.EQUALS, Double.NaN));
        assertThrows(IllegalArgumentException.class, Filters::and);
        assertThrows(IllegalArgumentException.class, MidOps::sum);
        assertThrows(IllegalArgumentException.class, () -> new CastOperation("f", CastType.JSON_CUSTOM, null));
        assertThrows(IllegalArgumentException.class, () -> new CastOperation("f", CastType.NUMBER, CustomType.GEO));
        assertInstanceOf(WithinFilter.class,
                Filters.within("f", List.of(GeoPoint.of(0, 0), GeoPoint.of(1, 0), GeoPoint.of(0, 1))));
        assertInstanceOf(FieldFilter.class, Filters.field("f").in(List.of(1, 2)));
        assertInstanceOf(FieldFilter.class, Filters.field("f").notIn(List.of(1)));
    }

    @Test
    public void test_nearest_and_map_operations_expose_their_parts() {
        final var nearest = Filters.nearest("f", Vector.of(1, 2), 3);
        final var exact = nearest.exact();
        assertFalse(nearest.isExact());
        assertTrue(exact.isExact());
        assertEquals("f", exact.field());
        assertEquals(Vector.of(1, 2), exact.query());
        assertEquals(3, exact.k());
        assertNotEquals(nearest, exact);
        assertEquals(exact, nearest.exact());
        assertEquals(exact.hashCode(), nearest.exact().hashCode());
        assertTrue(exact.toString().contains("exact"));
        assertFalse(nearest.toString().contains("exact"));
        final var removal = MapOps.remove("x");
        assertTrue(removal.removes());
        assertTrue(removal.operation().isEmpty());
        assertTrue(removal.condition().isEmpty());
        assertEquals("x", removal.field());
        final var set = MapOps.set("y", MidOps.abs("z")).when(Filters.script("s"));
        assertFalse(set.removes());
        assertTrue(set.condition().isPresent());
        assertEquals("a", MidOps.literal("a").text());
    }

    @Test
    public void test_regex_and_text_filters_serialise_only_the_options_they_set() {
        final var encoder = new PipelineEncoder(Json.defaults());
        assertEquals("{\"fieldOperatorType\":\"REGEX\",\"field\":\"email\",\"value\":\"^ann\\\\.\"}",
                encoder.filter(Filters.field("email").regex("^ann\\.")).toString());
        assertEquals("{\"fieldOperatorType\":\"REGEX\",\"field\":\"email\",\"value\":\"^ann\",\"flags\":\"im\"}",
                encoder.filter(Filters.field("email").regex("^ann", "im")).toString());
        assertEquals("{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\"}",
                encoder.filter(Filters.field("title").text("red shoe")).toString());
        assertEquals("{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\",\"match\":\"PHRASE\"}",
                encoder.filter(Filters.field("title").text("red shoe", TextMatch.PHRASE, false)).toString());
        assertEquals(
                "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red\",\"match\":\"ANY\",\"prefix\":true}",
                encoder.filter(Filters.field("title").text("red", TextMatch.ANY, true)).toString());
    }
}
