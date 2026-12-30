package org.ccg.mpp.cache;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.LogWriter;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class CacheFitWarningsTest {
    private static final String PROJECT = "fitProject";
    private static final String COLL = "fitColl";
    private static final String PK_WARNING = "The primary-key index of " + PROJECT + "|" + COLL;
    private static final String FIELD_WARNING = "The field index status|String of " + PROJECT + "|" + COLL;

    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Configuration configuration = Configuration.getInstance();
    private Long savedMaxMemory;
    private UserCache cache;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        savedMaxMemory = TestUtils.getPrivateField(configuration, "cacheMaxBytes", Long.class);
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", 1024L);
        cache = new UserCache();
        final var fs = mock(FileSystem.class);
        final var rows = new ArrayList<PkIndexEntry>();
        for (var i = 0; i < 500; i++) {
            rows.add(new PkIndexEntry(PROJECT, COLL, "row-" + i, i, 1, 0));
        }
        when(fs.readWholePkIndexFile(PROJECT, COLL)).thenReturn(rows);
        TestUtils.setPrivateField(cache, "fs", fs);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", savedMaxMemory);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void loadTwiceUnderLock() throws Exception {
        locks.lock(PROJECT, COLL);
        try {
            cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL);
            cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL);
            final List<FieldIndexEntry<?>> rows = new ArrayList<>();
            for (var i = 0; i < 50; i++) {
                rows.add(new FieldIndexEntry<>(PROJECT, COLL, "value-" + i, new HashSet<>(Set.of("id-" + i))));
            }
            cache.admitMaintainedFieldIndex(PROJECT, COLL, Cache.getIndexIdentifier("status", String.class), rows);
            cache.admitMaintainedFieldIndex(PROJECT, COLL, Cache.getIndexIdentifier("status", String.class), rows);
        } finally {
            locks.release(PROJECT, COLL);
        }
    }

    private static void assertLoggedTimes(MockedStatic<LogWriter> logWriter, String expected, int times) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains(expected))), times(times));
    }

    @Test
    public void anOutgrownIndexIsWarnedAboutOnceUntilItsCollectionIsDropped() throws Exception {
        try (var logWriter = mockStatic(LogWriter.class)) {
            loadTwiceUnderLock();
            assertLoggedTimes(logWriter, PK_WARNING, 1);
            assertLoggedTimes(logWriter, FIELD_WARNING, 1);

            cache.evictCollection(PROJECT, COLL);
            loadTwiceUnderLock();
            assertLoggedTimes(logWriter, PK_WARNING, 2);
            assertLoggedTimes(logWriter, FIELD_WARNING, 2);

            cache.evictProject(PROJECT);
            loadTwiceUnderLock();
            assertLoggedTimes(logWriter, PK_WARNING, 3);
        }
    }

    @Test
    public void anIndexThatFitsMaxMemoryIsNeverWarnedAbout() {
        final var warnings = new CacheFitWarnings();
        try (var logWriter = mockStatic(LogWriter.class)) {
            warnings.pkIndexOutgrows(PROJECT, COLL, 200L, 200L);
            warnings.fieldIndexOutgrows(PROJECT, COLL, "status|String", 200L, 200L);
            logWriter.verifyNoInteractions();
            warnings.pkIndexOutgrows(PROJECT, COLL, 201L, 200L);
            assertLoggedTimes(logWriter, PK_WARNING, 1);
        }
    }

    @Test
    public void aTypeCrowdedOutByOtherResidentsIsWarnedAboutOncePerHour() {
        final var clock = new AtomicLong();
        final var warnings = new CacheFitWarnings(clock::get);
        final var crowded = "No room in cacheMaxBytes for the field index status|String of " + PROJECT + "|" + COLL;
        final var crowdedPk = "No room in cacheMaxBytes for the primary-key index of " + PROJECT + "|" + COLL;
        try (var logWriter = mockStatic(LogWriter.class)) {
            warnings.fieldIndexRefused(PROJECT, COLL, "status|String", 150L, 200L, 120L);
            warnings.fieldIndexRefused(PROJECT, COLL, "status|String", 150L, 200L, 120L);
            warnings.pkIndexRefused(PROJECT, COLL, 150L, 200L, 120L);
            assertLoggedTimes(logWriter, crowded + ": it needs about 150 bytes and 80 are free", 1);
            assertLoggedTimes(logWriter, crowdedPk, 1);

            clock.addAndGet(CacheFitWarnings.CROWDED_OUT_INTERVAL_NANOS);
            warnings.fieldIndexRefused(PROJECT, COLL, "status|String", 150L, 200L, 120L);
            assertLoggedTimes(logWriter, crowded, 2);

            warnings.forgetCollection(Cache.getCollectionIdentifier(PROJECT, COLL));
            warnings.fieldIndexRefused(PROJECT, COLL, "status|String", 150L, 200L, 120L);
            warnings.fieldIndexRefused(PROJECT, COLL, "status|String", 250L, 200L, 120L);
            assertLoggedTimes(logWriter, crowded, 3);
            assertLoggedTimes(logWriter, FIELD_WARNING, 1);
        }
    }
}
