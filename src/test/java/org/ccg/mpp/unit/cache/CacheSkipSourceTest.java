package org.ccg.mpp.unit.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

public class CacheSkipSourceTest {
    private static final int DOCUMENTS = 120;
    private final Cache cache = IocContainer.get(Cache.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Configuration configuration = Configuration.getInstance();
    private long shippedPageSize;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        shippedPageSize = configuration.getMaxPageBytes();
        TestUtils.setPrivateField(configuration, "maxPageBytes", 1024L);
        TestUtils.createTestProjectAndCollection();
        final var objects = new ArrayList<JsonObject>();
        for (var i = 0; i < DOCUMENTS; i++) {
            final var doc = new JsonObject();
            doc.addProperty("_id", String.format("d%03d", i));
            doc.addProperty("payload", "value-" + i + "-".repeat(i % 7 * 10));
            objects.add(doc);
        }
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(objects);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            SaveOperationHelper.executeBulkSave(bulk);
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
        cache.userCache().evictCollectionDocuments(TestGlobals.PROJECT, TestGlobals.COLL);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "maxPageBytes", shippedPageSize);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static List<String> ids(Stream<DbEntry> entries) {
        try (entries) {
            return entries.map(DbEntry::get_id).toList();
        }
    }

    private List<String> underReadLock(SkipRead read) throws Exception {
        assertTrue(locks.tryLockRead(TestGlobals.PROJECT, TestGlobals.COLL, 5_000));
        try {
            return read.ids();
        } finally {
            locks.releaseRead(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }

    private interface SkipRead {
        List<String> ids() throws Exception;
    }

    private long pageCount() {
        return cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).size();
    }

    @Test
    public void test_a_skip_under_the_lock_tiles_the_plain_scan_across_page_boundaries() throws Exception {
        assertTrue(pageCount() > 3, "the fixture must span several pages");
        final var whole = underReadLock(
                () -> ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, 1)));
        cache.userCache().evictCollectionDocuments(TestGlobals.PROJECT, TestGlobals.COLL);
        for (var skip = 1; skip <= DOCUMENTS + 2; skip += 7) {
            final var at = skip;
            final var skipped = underReadLock(
                    () -> ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, at)));
            assertEquals(whole.subList(Math.min(at - 1, whole.size()), whole.size()), skipped, "skip " + at);
            assertFalse(cache.holdsWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL), "skip " + at + " admitted");
        }
    }

    @Test
    public void test_a_skip_under_the_lock_never_reads_the_skipped_pages() throws Exception {
        final var fs = IocContainer.get(FileSystem.class);
        final var spy = Mockito.spy(fs);
        final var firstPage = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .mapToLong(AdminPageEntry::getPage).min().orElseThrow();
        final var firstPageRows = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(row -> row.getPage() == firstPage).count();
        TestUtils.setPrivateField(cache, "fs", spy);
        try {
            final var skipped = underReadLock(() -> ids(
                    cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, firstPageRows + 1)));
            assertEquals(DOCUMENTS - firstPageRows - 1, skipped.size());
            verify(spy, never()).readWholeCollectionPage(eq(TestGlobals.PROJECT), eq(TestGlobals.COLL), eq(firstPage));
            verify(spy, Mockito.atLeastOnce()).readWholeCollectionPage(eq(TestGlobals.PROJECT), eq(TestGlobals.COLL),
                    anyLong());
        } finally {
            TestUtils.setPrivateField(cache, "fs", fs);
        }
    }

    @Test
    public void test_a_skip_without_the_lock_answers_like_a_plain_skip() throws Exception {
        final var plain = ids(cache.streamCollection(TestGlobals.PROJECT, TestGlobals.COLL).skip(37));

        final var skipped = ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, 37));

        assertEquals(plain, skipped);
        assertEquals(DOCUMENTS - 37, skipped.size());
    }

    @Test
    public void test_a_zero_skip_scans_everything_and_admits_the_collection() throws Exception {
        final var all = underReadLock(
                () -> ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, 0)));

        assertEquals(DOCUMENTS, all.size());
        assertTrue(cache.holdsWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL));
        assertEquals(ids(cache.streamCollection(TestGlobals.PROJECT, TestGlobals.COLL).skip(5)),
                ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, 5)));
    }

    @Test
    public void pageSkipUsesPageRowCountsWithoutReadingPk() throws Exception {
        final var whole = underReadLock(
                () -> ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, 1)));
        cache.userCache().evictCollectionDocuments(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.userCache().evictPkIndex(TestGlobals.PROJECT, TestGlobals.COLL);
        final var userCache = cache.userCache();
        final var fs = IocContainer.get(FileSystem.class);
        final var spy = Mockito.spy(fs);
        final var firstPage = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .mapToLong(AdminPageEntry::getPage).min().orElseThrow();
        TestUtils.setPrivateField(userCache, "fs", spy);
        TestUtils.setPrivateField(cache, "fs", spy);
        try {
            final var skipped = underReadLock(
                    () -> ids(cache.streamCollectionSkipping(TestGlobals.PROJECT, TestGlobals.COLL, DOCUMENTS / 2)));
            assertEquals(whole.subList(DOCUMENTS / 2 - 1, whole.size()), skipped);
        } finally {
            TestUtils.setPrivateField(userCache, "fs", fs);
            TestUtils.setPrivateField(cache, "fs", fs);
        }
        verify(spy, never()).readWholeCollectionPage(eq(TestGlobals.PROJECT), eq(TestGlobals.COLL), eq(firstPage));
        verify(spy, never()).readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL);
        verify(spy, never()).pkRowsFor(eq(TestGlobals.PROJECT), eq(TestGlobals.COLL), Mockito.anyCollection());
    }
}
