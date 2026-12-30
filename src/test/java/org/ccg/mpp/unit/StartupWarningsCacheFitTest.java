package org.ccg.mpp.unit;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import org.ccg.mpp.StartupWarnings;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.CacheSizeEstimator;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.config.HeapShares;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.LogWriter;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class StartupWarningsCacheFitTest {
    private static final int DOCUMENTS = 100_000;

    private final Configuration config = Configuration.getInstance();
    private Long savedMaxMemory;
    private Long savedMetadataCacheMaxBytes;
    private Boolean savedScriptsEnabled;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        savedMaxMemory = TestUtils.getPrivateField(config, "cacheMaxBytes", Long.class);
        savedMetadataCacheMaxBytes = TestUtils.getPrivateField(config, "metadataCacheMaxBytes", Long.class);
        savedScriptsEnabled = TestUtils.getPrivateField(config, "scriptsEnabled", Boolean.class);
        final var page = new AdminPageEntry(TestGlobals.PROJECT, TestGlobals.COLL, 0L);
        page.setDocumentCount(DOCUMENTS);
        IocContainer.get(Cache.class).addAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL, page);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(config, "cacheMaxBytes", savedMaxMemory);
        TestUtils.setPrivateField(config, "metadataCacheMaxBytes", savedMetadataCacheMaxBytes);
        TestUtils.setPrivateField(config, "scriptsEnabled", savedScriptsEnabled);
        TestUtils.standardTearDown();
    }

    private static void assertLogged(MockedStatic<LogWriter> logWriter, String expected) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains(expected))));
    }

    private static void assertNoPkIndexWarning(MockedStatic<LogWriter> logWriter) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains("The primary-key index of"))),
                never());
    }

    @Test
    public void aCollectionWhosePkIndexCannotFitIsWarnedAbout() throws Exception {
        TestUtils.setPrivateField(config, "cacheMaxBytes", DOCUMENTS * CacheSizeEstimator.minimumPkEntryBytes() - 1);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfCollectionsOutgrowMaxMemory();
            assertLogged(logWriter, "The primary-key index of " + TestGlobals.PROJECT + "|" + TestGlobals.COLL);
            assertLogged(logWriter, "Raise cacheMaxBytes above");
        }
    }

    @Test
    public void aCollectionThatFitsIsNotWarnedAbout() throws Exception {
        TestUtils.setPrivateField(config, "cacheMaxBytes", DOCUMENTS * CacheSizeEstimator.minimumPkEntryBytes());
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfCollectionsOutgrowMaxMemory();
            assertNoPkIndexWarning(logWriter);
        }
    }

    @Test
    public void anUnlimitedOrDisabledCacheIsNeverWarnedAbout() throws Exception {
        for (final var budget : new long[]{Globals.CACHE_UNLIMITED, Globals.CACHE_DISABLED}) {
            TestUtils.setPrivateField(config, "cacheMaxBytes", budget);
            try (var logWriter = mockStatic(LogWriter.class)) {
                StartupWarnings.warnIfCollectionsOutgrowMaxMemory();
                logWriter.verifyNoInteractions();
            }
        }
    }

    @Test
    public void clampIsLoggedOnce() throws Exception {
        final var aboveTheCeiling = HeapShares.cacheMaxBytesCeiling() + 1;
        TestUtils.setPrivateField(config, "cacheMaxBytes", aboveTheCeiling);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfCacheMaxBytesClamped();
            logWriter.verify(
                    () -> LogWriter.writeLogEntry(argThat(entry -> entry
                            .contains("cacheMaxBytes=" + aboveTheCeiling + " is more than 60% of the JVM heap"))),
                    times(1));
            assertLogged(logWriter, "the cache is capped at " + HeapShares.cacheMaxBytesCeiling() + " bytes");
        }
    }

    @Test
    public void aMaxMemoryWithinTheCeilingOrAutoIsNotClamped() throws Exception {
        for (final var configured : new String[]{"auto", String.valueOf(HeapShares.cacheMaxBytesCeiling()), "0",
                "-1"}) {
            TestUtils.setPrivateField(config, "cacheMaxBytes", configured);
            try (var logWriter = mockStatic(LogWriter.class)) {
                StartupWarnings.warnIfCacheMaxBytesClamped();
                logWriter.verifyNoInteractions();
            }
        }
    }

    @Test
    public void cachesExceedHeapCountsOneScriptBudget() throws Exception {
        final var xmx = Runtime.getRuntime().maxMemory();
        final var scriptBudget = config.getScriptMaxMemoryBytes();
        TestUtils.setPrivateField(config, "cacheMaxBytes", Globals.CACHE_DISABLED);
        TestUtils.setPrivateField(config, "scriptsEnabled", true);
        TestUtils.setPrivateField(config, "metadataCacheMaxBytes", xmx - scriptBudget);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfCachesExceedHeap();
            logWriter.verifyNoInteractions();
        }
        TestUtils.setPrivateField(config, "metadataCacheMaxBytes", xmx - scriptBudget + 1);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfCachesExceedHeap();
            assertLogged(logWriter, "one script budget " + scriptBudget);
        }
    }
}
