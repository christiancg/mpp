package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.IndexLogChange;
import org.ccg.mpp.fs.PendingFold;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.index.DeferredFold;
import org.ccg.mpp.ops.index.FieldIndexFolds;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class IndexHelperFoldTest {
    private static final String FIELD = "tag";
    private static final String SLOT_CLASS = "org.ccg.mpp.ops.index.FieldIndexSlot";
    private static final int IDS = 12;
    private static final String PADDING = "p".repeat(2000);
    private static final int BASE_ENTRIES = 5000;
    private static final String KEY_PADDING = "k".repeat(200);

    private final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem realFs = IocContainer.get(FileSystem.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final BackgroundTaskManager taskManager = IocContainer.get(BackgroundTaskManager.class);
    private Long savedMaxMemory;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        savedMaxMemory = TestUtils.getPrivateField(configuration, "maxMemoryBytes", Long.class);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateStaticField(FieldIndexFolds.class, "fs", realFs);
        TestUtils.setPrivateStaticField(Class.forName(SLOT_CLASS), "fs", realFs);
        TestUtils.setPrivateField(configuration, "maxMemoryBytes", savedMaxMemory);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private List<String> ids() {
        final var ids = new ArrayList<String>(IDS);
        for (var i = 0; i < IDS; i++) {
            ids.add("id" + i);
        }
        return ids;
    }

    private void saveRound(int round) throws Exception {
        final var objects = new ArrayList<JsonObject>(IDS);
        for (final var id : ids()) {
            final var doc = new JsonObject();
            doc.add(Globals.PK_FIELD, new JsonString(id));
            doc.add(FIELD, new JsonString(PADDING + round + "-" + id));
            objects.add(doc);
        }
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(objects);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            SaveOperationHelper.executeBulkSave(request);
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
        TestUtils.discardQueuedBackgroundEvents(taskManager);
    }

    private void indexTheField() throws Exception {
        saveRound(0);
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of(FIELD));
    }

    private static File logOf(String field) {
        return new File(TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL,
                TestGlobals.COLL + "-" + field + "-String" + Globals.INDEX_LOG_FILE_EXTENSION);
    }

    private record Parked(boolean collectionHeld, boolean indexHeld, boolean writerGotIn) {
    }

    @Test
    public void foldRunsAfterCollectionLockReleased() throws Exception {
        indexTheField();
        final var spied = spy(realFs);
        TestUtils.setPrivateStaticField(FieldIndexFolds.class, "fs", spied);
        final var parked = new CopyOnWriteArrayList<Parked>();
        doAnswer(invocation -> {
            final var collectionHeld = locks.holdsCollectionLock(TestGlobals.PROJECT, TestGlobals.COLL);
            final var indexHeld = locks.holdsIndexLock(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
            final var writerGotIn = CompletableFuture.supplyAsync(() -> {
                try {
                    final var got = locks.tryLockWrite(TestGlobals.PROJECT, TestGlobals.COLL, 2_000L);
                    if (got) {
                        locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
                    }
                    return got;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }).get();
            parked.add(new Parked(collectionHeld, indexHeld, writerGotIn));
            return invocation.callRealMethod();
        }).when(spied).fold(any());

        for (var round = 1; round <= 6 && parked.isEmpty(); round++) {
            saveRound(round);
            IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, ids());
        }

        assertEquals(1, parked.size(), "the log outgrew its threshold once");
        assertFalse(parked.getFirst().collectionHeld(), "the fold runs after the collection lock is released");
        assertTrue(parked.getFirst().indexHeld(), "the fold holds the field's index write lock");
        assertTrue(parked.getFirst().writerGotIn(), "a writer acquires the collection while the fold is parked");
        assertFalse(logOf(FIELD).exists(), "the fold landed");
        final var indexed = new HashSet<String>();
        for (final var entry : realFs.readWholeFieldIndexFiles(TestGlobals.PROJECT, TestGlobals.COLL, FIELD,
                String.class)) {
            assertEquals(1, entry.getIds().size());
            assertTrue(entry.getValue().endsWith("-" + entry.getIds().iterator().next()));
            indexed.addAll(entry.getIds());
        }
        assertEquals(Set.copyOf(ids()), indexed);
    }

    private static List<FieldIndexEntry<?>> baseEntries(String suffix) {
        final var entries = new ArrayList<FieldIndexEntry<?>>(BASE_ENTRIES);
        for (var i = 0; i < BASE_ENTRIES; i++) {
            entries.add(new FieldIndexEntry<>(TestGlobals.PROJECT, TestGlobals.COLL,
                    String.format("a%05d%s%s", i, KEY_PADDING, suffix), new HashSet<>(Set.of("b" + i))));
        }
        return entries;
    }

    private static List<IndexLogChange> addedKeys(int count) {
        final var changes = new ArrayList<IndexLogChange>(count);
        for (var i = 0; i < count; i++) {
            changes.add(new IndexLogChange(String.format("z%05d%s", i, KEY_PADDING), List.of("n" + i), List.of()));
        }
        return changes;
    }

    private PendingFold appendBetweenAnEighthAndAllOfTheBase(String field, boolean refused) throws Exception {
        final var base = baseEntries(field);
        realFs.writeIndexFile(TestGlobals.PROJECT, TestGlobals.COLL, field, Map.of(String.class, base));
        return realFs.appendIndexLog(TestGlobals.PROJECT, TestGlobals.COLL, field, "String",
                addedKeys(BASE_ENTRIES / 5), base, refused);
    }

    @Test
    public void refusedTypeFoldsAtEighthOfIdx() throws Exception {
        final var refused = appendBetweenAnEighthAndAllOfTheBase("refused", true);
        final var cached = appendBetweenAnEighthAndAllOfTheBase("cached", false);

        assertNotNull(refused, "a refused type folds once its log reaches an eighth of its .idx");
        assertNull(cached, "a cacheable type keeps logging until its log reaches its .idx");
        assertEquals(PendingFold.Outcome.FOLDED, realFs.fold(refused));
        assertFalse(logOf("refused").exists());
        assertTrue(logOf("cached").exists());
    }

    @Test
    public void aRefusedTypeAppendsWithTheRefusedThreshold() throws Exception {
        indexTheField();
        TestUtils.setPrivateField(configuration, "maxMemoryBytes", Globals.CACHE_DISABLED);
        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        final var spied = spy(realFs);
        TestUtils.setPrivateStaticField(Class.forName(SLOT_CLASS), "fs", spied);
        saveRound(1);

        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, ids());

        verify(spied, atLeastOnce()).appendIndexLog(anyString(), anyString(), eq(FIELD), eq("String"), any(), any(),
                eq(true));
    }

    @Test
    public void aFoldIsSkippedOnceAnotherAppendMovedTheLogOn() throws Exception {
        final var first = realFs.appendIndexLog(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, "String",
                addedKeys(BASE_ENTRIES / 5), List.of(baseEntries("").getFirst()), false);
        final var second = realFs.appendIndexLog(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, "String", addedKeys(1),
                List.of(baseEntries("").getFirst()), false);

        assertNotNull(first);
        assertNotNull(second);
        assertEquals(PendingFold.Outcome.SKIPPED, realFs.fold(first));
        assertTrue(logOf(FIELD).exists(), "a stale fold must not drop the later append");
        assertEquals(PendingFold.Outcome.FOLDED, realFs.fold(second));
        assertFalse(logOf(FIELD).exists());
    }

    private List<Long> foldedLogLengths() throws Exception {
        final var spied = spy(realFs);
        TestUtils.setPrivateStaticField(FieldIndexFolds.class, "fs", spied);
        final var lengths = new CopyOnWriteArrayList<Long>();
        doAnswer(invocation -> {
            lengths.add(logOf(FIELD).length());
            return invocation.callRealMethod();
        }).when(spied).fold(any());
        return lengths;
    }

    private void saveAndMaintain(int round) throws Exception {
        saveRound(round);
        IndexHelper.bulkUpdateIndexes(TestGlobals.PROJECT, TestGlobals.COLL, ids());
    }

    private String identifier() {
        return Cache.getIndexIdentifier(FIELD, String.class);
    }

    @Test
    public void test_a_resident_type_past_its_base_is_marked_due_and_not_folded() throws Exception {
        indexTheField();
        final var folded = foldedLogLengths();
        saveAndMaintain(1);
        assertNotNull(cache.residentFieldIndex(TestGlobals.PROJECT, TestGlobals.COLL, identifier()));

        saveAndMaintain(2);

        assertTrue(folded.isEmpty(), "a resident type under four times its base waits for the index to go quiet");
        assertTrue(logOf(FIELD).length() >= Globals.FIELD_INDEX_LOG_MIN_BYTES, "the log is past its fold threshold");
    }

    @Test
    public void test_a_resident_type_past_four_times_its_base_folds_after_unlock() throws Exception {
        indexTheField();
        final var folded = foldedLogLengths();

        for (var round = 1; round <= 8 && folded.isEmpty(); round++) {
            saveAndMaintain(round);
        }

        assertEquals(1, folded.size(), "the resident type folds once its log passes the ceiling");
        assertTrue(folded.getFirst() >= Globals.RESIDENT_INDEX_FOLD_CEILING * Globals.FIELD_INDEX_LOG_MIN_BYTES,
                "only a log at four times its base folds right after the batch");
        assertFalse(logOf(FIELD).exists());
        assertFalse(locks.holdsCollectionLock(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_a_type_loaded_from_disk_in_the_batch_still_folds_after_unlock() throws Exception {
        indexTheField();
        final var folded = foldedLogLengths();
        saveAndMaintain(1);
        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);

        saveAndMaintain(2);

        assertEquals(1, folded.size(), "a type read from disk folds as soon as its log reaches its base");
        assertTrue(folded.getFirst() < Globals.RESIDENT_INDEX_FOLD_CEILING * Globals.FIELD_INDEX_LOG_MIN_BYTES);
        assertFalse(logOf(FIELD).exists());
    }

    @Test
    public void test_a_refused_type_keeps_the_eighth_threshold() throws Exception {
        final var refused = appendBetweenAnEighthAndAllOfTheBase("refused", true);
        final var logOnly = realFs.appendIndexLogOnly(TestGlobals.PROJECT, TestGlobals.COLL, "logonly", "String",
                addedKeys(BASE_ENTRIES / 5), () -> null);

        assertNotNull(refused, "a refused type is due at an eighth of its base");
        assertNotNull(logOnly);
        assertTrue(logOnly.pastResidentCeiling(), "a log-only fold is never deferred");
        indexTheField();
        TestUtils.setPrivateField(configuration, "maxMemoryBytes", Globals.CACHE_DISABLED);
        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        final var folded = foldedLogLengths();

        for (var round = 1; round <= 3 && folded.isEmpty(); round++) {
            saveAndMaintain(round);
        }

        assertEquals(1, folded.size(), "a type that cannot be cached folds right after its batch");
        assertFalse(logOf(FIELD).exists());
    }

    @Test
    public void aFoldWhoseSourceCannotBeReadKeepsTheLog() throws Exception {
        final var pending = realFs.appendIndexLogOnly(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, "String",
                addedKeys(BASE_ENTRIES / 5), () -> null);
        assertNotNull(pending);

        FieldIndexFolds
                .runAfterUnlock(List.of(new DeferredFold(Cache.getIndexIdentifier(FIELD, String.class), pending)));

        assertTrue(logOf(FIELD).exists(), "the changes stay logged for the next append to fold");
        assertFalse(locks.holdsIndexLock(TestGlobals.PROJECT, TestGlobals.COLL, FIELD));
    }
}
