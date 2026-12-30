package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.ccg.mpp.analyze.ReadObserver;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.custom_types.JsonGeo;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.GeoSpatialIndexHelper;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.req.agg.operators.CustomOperator;
import org.ccg.mpp.test.IndexRaceSupport;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class GeoSpatialIndexHelperTest {
    @Test
    public void test_distance_greater_than_is_not_index_accelerable() throws Exception {
        final var target = new JsonGeo("#geo(40.0,-74.0)");
        final var args = new JsonObject();
        args.add("value", target);
        args.add("comparator", new JsonString("GREATER_THAN"));
        args.add("distance", new JsonNumber(1000));
        final var op = new CustomOperator("distance", "location", target, args);

        assertNull(GeoSpatialIndexHelper.candidateIds(op, "project", "coll", ReadObserver.NONE));
    }

    @Test
    public void test_unknown_custom_operator_is_not_index_accelerable() throws Exception {
        final var op = new CustomOperator("mystery", "location", null, new JsonObject());

        assertNull(GeoSpatialIndexHelper.candidateIds(op, "project", "coll", ReadObserver.NONE));
    }

    private static void seedGeoIndex() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        final var cache = IocContainer.get(Cache.class);
        for (var i = 0; i < 40; i++) {
            final var object = new JsonObject();
            object.add(Globals.PK_FIELD, new JsonString("g" + i));
            object.add("location", new JsonGeo("#geo(40." + i + ",-74.0)"));
            final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, object);
            entry.set_id("g" + i);
            TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
        }
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "location");
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("location"));
    }

    private static CustomOperator withinRadius() {
        final var target = new JsonGeo("#geo(40.5,-74.0)");
        final var args = new JsonObject();
        args.add("value", target);
        args.add("comparator", new JsonString("SMALLER_THAN"));
        args.add("distance", new JsonNumber(500_000));
        return new CustomOperator("distance", "location", target, args);
    }

    @Test
    public void test_bounding_box_collect_holds_the_field_lock() throws Exception {
        seedGeoIndex();
        try {
            final var operator = withinRadius();
            IndexRaceSupport.readWhileTheIndexerChurns(TestGlobals.PROJECT, TestGlobals.COLL, "location", JsonGeo.class,
                    () -> assertNotNull(GeoSpatialIndexHelper.candidateIds(operator, TestGlobals.PROJECT,
                            TestGlobals.COLL, ReadObserver.NONE)));
        } finally {
            TestUtils.standardTearDown();
        }
    }

    private static CustomOperator withinAntimeridianPolygon() {
        final var polygon = new JsonArray();
        polygon.add(new JsonGeo("#geo(1.0,170.0)"));
        polygon.add(new JsonGeo("#geo(1.0,175.0)"));
        polygon.add(new JsonGeo("#geo(-1.0,-175.0)"));
        polygon.add(new JsonGeo("#geo(-1.0,-170.0)"));
        final var args = new JsonObject();
        args.add("polygon", polygon);
        return new CustomOperator("within", "location", null, args);
    }

    @Test
    public void test_within_polygon_candidate_set_includes_a_point_just_across_the_antimeridian() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        try {
            final var cache = IocContainer.get(Cache.class);
            final var object = new JsonObject();
            object.add(Globals.PK_FIELD, new JsonString("dateline"));
            object.add("location", new JsonGeo("#geo(0.0,178.0)"));
            final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, object);
            entry.set_id("dateline");
            TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, entry);
            IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, "location");
            cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of("location"));

            final var candidates = GeoSpatialIndexHelper.candidateIds(withinAntimeridianPolygon(), TestGlobals.PROJECT,
                    TestGlobals.COLL, ReadObserver.NONE);

            assertNotNull(candidates);
            assertTrue(candidates.contains("dateline"),
                    "a point just across the antimeridian must not be excluded by an inverted bounding box");
        } finally {
            TestUtils.standardTearDown();
        }
    }
}
