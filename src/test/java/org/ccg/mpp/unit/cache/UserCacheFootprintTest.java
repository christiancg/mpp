package org.ccg.mpp.unit.cache;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.ccg.mpp.cache.AccessKind;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.CacheResidents;
import org.ccg.mpp.cache.CacheSizeEstimator;
import org.ccg.mpp.cache.CacheableResource;
import org.ccg.mpp.cache.Measure;
import org.ccg.mpp.cache.MemoryManagement;
import org.ccg.mpp.cache.UserCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.index.FieldIndexBatch;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class UserCacheFootprintTest {
    private static final String PROJECT = "footprintProject";
    private static final String COLL = "footprintColl";

    @BeforeEach
    public void setUp() throws NoSuchFieldException, IllegalAccessException, IOException {
        TestUtils.standardInitialSetup();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    private static DbEntry entry(String id, String payload) {
        final var data = new JsonObject();
        data.addProperty("payload", payload);
        final var dbEntry = new DbEntry();
        dbEntry.setProjectName(PROJECT);
        dbEntry.setCollectionName(COLL);
        dbEntry.set_id(id);
        dbEntry.setData(data);
        return dbEntry;
    }

    private static long trackedCollectionBytes(UserCache cache) {
        var total = 0L;
        for (final var resource : cache.listCacheableResources()) {
            if (resource.kind() == AccessKind.COLLECTION && PROJECT.equals(resource.projectName())) {
                total += resource.estimatedSizeBytes();
            }
        }
        return total;
    }

    private static long recomputedCollectionBytes(UserCache cache) {
        final var cached = cache.getCachedCollection(PROJECT, COLL);
        if (cached == null) {
            return 0L;
        }
        var total = 0L;
        for (final var dbEntry : cached.values()) {
            total += CacheSizeEstimator.estimateCollectionEntry(dbEntry);
        }
        return total;
    }

    private static void assertTrackedMatchesRecomputed(UserCache cache) {
        assertEquals(recomputedCollectionBytes(cache), trackedCollectionBytes(cache),
                "tracked footprint must equal a full recomputation");
    }

    @Test
    public void test_tracked_footprint_matches_after_inserts() {
        final var cache = new UserCache();
        for (var i = 0; i < 25; i++) {
            cache.addEntryToCache(PROJECT, COLL, entry("id" + i, "payload-" + i));
        }
        assertTrue(trackedCollectionBytes(cache) > 0);
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_matches_after_replacing_an_entry_with_a_bigger_one() {
        final var cache = new UserCache();
        cache.addEntryToCache(PROJECT, COLL, entry("id1", "small"));
        final var before = trackedCollectionBytes(cache);

        cache.addEntryToCache(PROJECT, COLL, entry("id1", "a considerably longer payload than before"));

        assertTrue(trackedCollectionBytes(cache) > before);
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_matches_after_replacing_an_entry_with_a_smaller_one() {
        final var cache = new UserCache();
        cache.addEntryToCache(PROJECT, COLL, entry("id1", "a considerably longer payload than before"));
        final var before = trackedCollectionBytes(cache);

        cache.addEntryToCache(PROJECT, COLL, entry("id1", "small"));

        assertTrue(trackedCollectionBytes(cache) < before);
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_matches_after_bulk_insert() {
        final var cache = new UserCache();
        final var entries = new ArrayList<DbEntry>();
        for (var i = 0; i < 30; i++) {
            entries.add(entry("bulk" + i, "payload-" + i));
        }
        cache.addEntriesToCache(PROJECT, COLL, entries);
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_matches_after_evicting_one_entry() {
        final var cache = new UserCache();
        for (var i = 0; i < 10; i++) {
            cache.addEntryToCache(PROJECT, COLL, entry("id" + i, "payload-" + i));
        }
        final var before = trackedCollectionBytes(cache);

        cache.evictEntry(PROJECT, COLL, "id3");

        assertTrue(trackedCollectionBytes(cache) < before);
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_is_zero_after_evicting_the_collection() {
        final var cache = new UserCache();
        for (var i = 0; i < 10; i++) {
            cache.addEntryToCache(PROJECT, COLL, entry("id" + i, "payload-" + i));
        }
        cache.evictCollection(PROJECT, COLL);

        assertEquals(0L, trackedCollectionBytes(cache));
        assertTrackedMatchesRecomputed(cache);
    }

    @Test
    public void test_tracked_footprint_matches_under_mixed_traffic() {
        final var cache = new UserCache();
        for (var round = 0; round < 8; round++) {
            for (var i = 0; i < 12; i++) {
                cache.addEntryToCache(PROJECT, COLL, entry("id" + i, "payload-" + round + "-" + "x".repeat(round)));
            }
            if (round % 3 == 0) {
                cache.evictEntry(PROJECT, COLL, "id" + round);
            }
            assertTrackedMatchesRecomputed(cache);
        }
    }

    private static final String FIELD = "status";
    private static final long COUNT_ONLY_BYTES_PER_ENTRY = CacheSizeEstimator.estimateFieldIndexSizeByCount(1);

    private static final AtomicInteger FIELD_INDEX_ITERATIONS = new AtomicInteger();

    private static final class IterationCountingList extends ArrayList<FieldIndexEntry<?>> {
        @Override
        @SuppressWarnings("NullableProblems")
        public Iterator<FieldIndexEntry<?>> iterator() {
            FIELD_INDEX_ITERATIONS.incrementAndGet();
            return super.iterator();
        }
    }

    private static IterationCountingList publishFieldIndex(UserCache cache) {
        FIELD_INDEX_ITERATIONS.set(0);
        final var published = new IterationCountingList();
        for (var i = 0; i < 3; i++) {
            published.add(new FieldIndexEntry<>(PROJECT, COLL, "value-" + i, Set.of("id" + i, "other" + i)));
        }
        CacheResidents.residentUnmeasuredFieldIndex(cache, Cache.getCollectionIdentifier(PROJECT, COLL),
                Cache.getIndexIdentifier(FIELD, String.class), published);
        FIELD_INDEX_ITERATIONS.set(0);
        return published;
    }

    private static long fieldIndexBytes(UserCache cache) {
        return cache.listCacheableResources().stream().filter(resource -> resource.kind() == AccessKind.FIELD_INDEX)
                .mapToLong(CacheableResource::estimatedSizeBytes).sum();
    }

    @Test
    public void test_a_field_index_is_not_iterated_while_its_writer_holds_the_lock() throws Exception {
        final var cache = new UserCache();
        final var published = publishFieldIndex(cache);
        final var locks = IocContainer.get(ResourceLocking.class);
        final var held = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var writer = new Thread(() -> {
            try {
                locks.lockIndex(PROJECT, COLL, FIELD);
                held.countDown();
                release.await();
                locks.releaseIndex(PROJECT, COLL, FIELD);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        writer.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));

        final var estimate = fieldIndexBytes(cache);

        release.countDown();
        writer.join(5_000);
        assertEquals(published.size() * COUNT_ONLY_BYTES_PER_ENTRY, estimate,
                "an index whose writer is mid-append is estimated by its size alone");
        assertEquals(0, FIELD_INDEX_ITERATIONS.get(), "the estimate must not walk a list its writer is appending to");
    }

    @Test
    public void test_a_field_index_is_measured_in_full_when_its_lock_is_free() {
        final var cache = new UserCache();
        final var published = publishFieldIndex(cache);

        assertTrue(fieldIndexBytes(cache) > published.size() * COUNT_ONLY_BYTES_PER_ENTRY,
                "with no writer the estimate counts every value and id");
    }

    @Test
    public void test_the_index_writer_can_still_measure_its_own_index() throws Exception {
        final var cache = new UserCache();
        final var published = publishFieldIndex(cache);
        final var locks = IocContainer.get(ResourceLocking.class);
        locks.lockIndex(PROJECT, COLL, FIELD);
        try {
            assertTrue(fieldIndexBytes(cache) > published.size() * COUNT_ONLY_BYTES_PER_ENTRY,
                    "the worker loading an index measures it in full under its own write lock");
        } finally {
            locks.releaseIndex(PROJECT, COLL, FIELD);
        }
    }

    private static final long FINITE_BUDGET = 1L << 30;

    private static long withFiniteBudget(TestBody body) throws Exception {
        return withBudget(FINITE_BUDGET, body);
    }

    private static long withBudget(long budget, TestBody body) throws Exception {
        final var configuration = Configuration.getInstance();
        final var original = configuration.getMaxMemoryBytes();
        TestUtils.setPrivateField(configuration, "maxMemoryBytes", budget);
        try {
            FIELD_INDEX_ITERATIONS.set(0);
            body.run();
            return FIELD_INDEX_ITERATIONS.get();
        } finally {
            TestUtils.setPrivateField(configuration, "maxMemoryBytes", original);
        }
    }

    @FunctionalInterface
    private interface TestBody {
        void run() throws Exception;
    }

    @Test
    public void admissionDoesNotRemeasureResidentIndexes() throws Exception {
        final var cache = new UserCache();
        publishFieldIndex(cache);

        final var iterations = withFiniteBudget(
                () -> cache.addEntryToCache(PROJECT, COLL, entry("admitted", "payload")));

        assertEquals(0, iterations, "admission sums remembered sizes and must not walk a resident index");
        assertNotNull(cache.getCachedCollection(PROJECT, COLL).get("admitted"));
    }

    @Test
    public void sweepStillMeasuresFully() throws Exception {
        final var userCache = IocContainer.get(UserCache.class);
        final var memoryManagement = IocContainer.get(MemoryManagement.class);
        publishFieldIndex(userCache);
        try {
            assertEquals(0, withFiniteBudget(() -> memoryManagement.ensureHeadroomForBytes(1L)),
                    "the write path's headroom check uses remembered sizes");
            assertTrue(withBudget(rememberedBytesOf(userCache) * 2, memoryManagement::runEvictionSweep) > 0,
                    "the 5 s sweep measures an index it has no measure of once the cache is half of its budget");
            assertEquals(0, withFiniteBudget(() -> userCache.listCacheableResources(Measure.FULL)),
                    "nothing changed since the sweep measured it");
            assertTrue(withFiniteBudget(() -> userCache.listCacheableResources(Measure.FULL_FORCED)) > 0);
            assertEquals(0, withFiniteBudget(() -> userCache.listCacheableResources(Measure.REMEMBERED)));
        } finally {
            userCache.evictCollection(PROJECT, COLL);
        }
    }

    private static long rememberedBytesOf(UserCache cache) {
        return cache.listCacheableResources(Measure.REMEMBERED).stream()
                .mapToLong(CacheableResource::estimatedSizeBytes).sum();
    }

    @Test
    public void sweepSkipsTheFullMeasureWhileTheCacheIsFarBelowItsBudget() throws Exception {
        final var userCache = IocContainer.get(UserCache.class);
        final var memoryManagement = IocContainer.get(MemoryManagement.class);
        publishFieldIndex(userCache);
        try {
            assertEquals(0, withFiniteBudget(memoryManagement::runEvictionSweep),
                    "a cache far below its budget has nothing to evict, so the sweep must not walk its indexes");
        } finally {
            userCache.evictCollection(PROJECT, COLL);
        }
    }

    @Test
    public void growthPastTheCapSignalsTheSweep() throws Exception {
        final var cache = new UserCache();
        final var signals = new AtomicInteger();
        cache.onOverBudget(signals::incrementAndGet);
        final var published = publishFieldIndex(cache);
        final var indexKey = Cache.getIndexIdentifier(FIELD, String.class);
        cache.listCacheableResources(Measure.FULL);
        final var remembered = rememberedBytesOf(cache);

        withBudget(remembered, () -> cache.rememberFieldIndexBatch(PROJECT, COLL, indexKey, published.size(), 0L, 0));
        assertEquals(0, signals.get(), "a cache at its budget is not over it");

        cache.onOverBudget(signals::incrementAndGet);
        withBudget(remembered, () -> cache.rememberFieldIndexBatch(PROJECT, COLL, indexKey, published.size(),
                64L * published.size(), 1));
        assertEquals(1, signals.get(), "a batch that grows the cache past its budget wakes the sweep");

        cache.onOverBudget(null);
        withBudget(remembered, () -> cache.rememberFieldIndexBatch(PROJECT, COLL, indexKey, published.size(),
                64L * published.size(), 1));
        assertEquals(1, signals.get(), "with no sweep running nothing is signalled");
    }

    @Test
    public void signalsWithinOneCheckIntervalComputeTheFootprintOnce() throws Exception {
        final var cache = new UserCache();
        final var signals = new AtomicInteger();
        cache.onOverBudget(signals::incrementAndGet);
        final var frozenClock = new AtomicLong(42L);
        final var signal = TestUtils.getPrivateField(cache, "overBudget", Object.class);
        TestUtils.setPrivateField(signal, "clock", (LongSupplier) frozenClock::get);
        TestUtils.setPrivateField(signal, "nextCheckNanos", new AtomicLong(frozenClock.get()));
        publishFieldIndex(cache);

        withBudget(1L, () -> {
            cache.signalIfOverBudget();
            cache.signalIfOverBudget();
        });
        assertEquals(1, signals.get(), "a second check inside the interval is skipped");

        frozenClock.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        withBudget(1L, cache::signalIfOverBudget);
        assertEquals(2, signals.get(), "the next interval checks again");
    }

    @Test
    public void noSignalWhenCachingIsUnlimitedOrDisabled() throws Exception {
        final var cache = new UserCache();
        final var signals = new AtomicInteger();
        cache.onOverBudget(signals::incrementAndGet);
        final var published = publishFieldIndex(cache);
        final var indexKey = Cache.getIndexIdentifier(FIELD, String.class);

        for (final var budget : List.of(Globals.CACHE_UNLIMITED, Globals.CACHE_DISABLED)) {
            withBudget(budget, () -> {
                cache.rememberFieldIndexBatch(PROJECT, COLL, indexKey, published.size(), 1L << 20, 1);
                cache.signalIfOverBudget();
            });
        }

        assertEquals(0, signals.get());
    }

    @Test
    public void anInsertGrowingTheResidentPkIndexPastTheCapSignalsTheSweep() throws Exception {
        TestUtils.createTestProjectAndCollection();
        final var userCache = IocContainer.get(UserCache.class);
        final var signals = new AtomicInteger();
        userCache.onOverBudget(signals::incrementAndGet);
        try {
            withFiniteBudget(() -> save("first"));
            assertEquals(0, signals.get());
            assertNotNull(userCache.getCachedCollection(TestGlobals.PROJECT, TestGlobals.COLL),
                    "the first save is cached");

            userCache.onOverBudget(signals::incrementAndGet);
            withBudget(1L, () -> save("second"));

            assertTrue(signals.get() > 0, "the insert grew a resident primary-key index past the budget");
        } finally {
            userCache.onOverBudget(null);
            userCache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }

    private static void save(String id) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        request.setDocument(object);
        request.set_id(id);
        IocContainer.get(OperationProcessor.class).processMessage(request);
    }

    private static long rememberedStatusBytes(UserCache cache, Measure measure) {
        return cache.listCacheableResources(measure).stream()
                .filter(resource -> resource.kind() == AccessKind.FIELD_INDEX
                        && TestGlobals.PROJECT.equals(resource.projectName())
                        && Cache.getIndexIdentifier(FIELD, String.class).equals(resource.indexKey()))
                .mapToLong(CacheableResource::estimatedSizeBytes).sum();
    }

    @Test
    public void batchUpdatesRememberedAverage() throws Exception {
        TestUtils.createTestProjectAndCollection();
        final var userCache = IocContainer.get(UserCache.class);
        final var locks = IocContainer.get(ResourceLocking.class);
        IocContainer.get(FileSystem.class).writeIndexFile(TestGlobals.PROJECT, TestGlobals.COLL, FIELD,
                Map.of(String.class, List.of(new FieldIndexEntry<>(TestGlobals.PROJECT, TestGlobals.COLL, "v",
                        new HashSet<>(Set.of("a"))))));
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            userCache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, String.class);
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
        final var before = rememberedStatusBytes(userCache, Measure.REMEMBERED);

        locks.lockIndex(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        try {
            final var ids = new ArrayList<String>();
            for (var i = 0; i < 50; i++) {
                ids.add("a-rather-long-document-identifier-" + i);
            }
            final var batch = FieldIndexBatch.open(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, ids);
            for (final var id : ids) {
                batch.apply(id, new JsonString("v"));
            }
            batch.flush();
        } finally {
            locks.releaseIndex(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        }

        final var remembered = rememberedStatusBytes(userCache, Measure.REMEMBERED);
        final var measured = rememberedStatusBytes(userCache, Measure.FULL);
        assertTrue(remembered > before,
                "50 new ids must grow the remembered footprint: " + before + " -> " + remembered);
        assertEquals(measured, remembered, 64, "the remembered size tracks a full measurement");
    }
}
