package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.DeadLetteredRunCap;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.TriggerRunRecovery;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DeadLetteredRunCapTest {
    private static final String OTHER_PROJECT = "otherdb";
    private final Configuration configuration = Configuration.getInstance();

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TriggerTestSupport.consumeAllPendingRuns();
        configuration.override(ConfigKey.MAX_DEAD_LETTERED_RUNS_PER_PROJECT, "3");
    }

    @AfterEach
    public void tearDown() throws Exception {
        configuration.override(ConfigKey.MAX_DEAD_LETTERED_RUNS_PER_PROJECT,
                ConfigKey.MAX_DEAD_LETTERED_RUNS_PER_PROJECT.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static void seedDead(String projectName, String... runIds) throws Exception {
        final var now = System.currentTimeMillis();
        final var runs = new ArrayList<AdminTriggerRunEntry>();
        for (var index = 0; index < runIds.length; index++) {
            runs.add(TriggerRunIndexTest.run(runIds[index], TriggerRunLog.currentNodeId(), projectName,
                    now - 60_000L + index * 1_000L, TriggerRunStatus.DEAD_LETTERED));
        }
        AdminOperationHelper.saveTriggerRuns(runs);
    }

    private static String deadLetterNow() {
        final var data = new JsonObject();
        data.add(Globals.PK_FIELD, new JsonString("doc"));
        final var runId = TriggerRunLog.record(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT,
                TestGlobals.COLL, "audit", "recalc", EventType.CREATED, false, "alice", 0, System.currentTimeMillis(),
                List.of(DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, data))));
        assertNotNull(runId);
        TriggerRunLog.markAttempt(runId, TriggerRunStatus.DEAD_LETTERED, 3, "boom", 0L);
        return runId;
    }

    private static Set<String> deadLetteredRunsIn(String projectName) throws Exception {
        final var runs = new TreeSet<String>();
        for (final var entry : TriggerRunLog.pending()) {
            if (entry.getStatus() == TriggerRunStatus.DEAD_LETTERED && projectName.equals(entry.getTargetProject())) {
                runs.add(entry.getTriggerRunId());
            }
        }
        return runs;
    }

    @Test
    public void deadLetterCapDropsOldestBeyondCap() throws Exception {
        seedDead(TestGlobals.PROJECT, "old-0", "old-1", "old-2", "old-3");

        final String newest;
        try (var admin = mockStatic(AdminOperationHelper.class, CALLS_REAL_METHODS)) {
            newest = deadLetterNow();

            admin.verify(() -> AdminOperationHelper.deleteTriggerRuns(List.of("old-0|0", "old-1|0")), times(1));
            admin.verify(() -> AdminOperationHelper.deleteTriggerRuns(anyList()), times(1));
        }

        assertEquals(new TreeSet<>(Set.of("old-2", "old-3", newest)), deadLetteredRunsIn(TestGlobals.PROJECT));
    }

    @Test
    public void deadLetterCapIsPerProject() throws Exception {
        seedDead(OTHER_PROJECT, "other-0", "other-1", "other-2", "other-3", "other-4");
        seedDead(TestGlobals.PROJECT, "old-0", "old-1", "old-2");

        final var newest = deadLetterNow();

        assertEquals(new TreeSet<>(Set.of("old-1", "old-2", newest)), deadLetteredRunsIn(TestGlobals.PROJECT));
        assertEquals(5, deadLetteredRunsIn(OTHER_PROJECT).size(),
                "a dead-lettered run in one project never trims another");
    }

    @Test
    public void sweepCapsEveryProject() throws Exception {
        seedDead(OTHER_PROJECT, "other-0", "other-1", "other-2", "other-3", "other-4");
        seedDead(TestGlobals.PROJECT, "old-0", "old-1", "old-2", "old-3");

        TriggerRunRecovery.sweep();

        assertEquals(new TreeSet<>(Set.of("other-2", "other-3", "other-4")), deadLetteredRunsIn(OTHER_PROJECT));
        assertEquals(new TreeSet<>(Set.of("old-1", "old-2", "old-3")), deadLetteredRunsIn(TestGlobals.PROJECT));
        assertEquals(0, DeadLetteredRunCap.enforce(null), "a capped log has nothing left to drop");
    }

    @Test
    public void zeroCapKeepsEveryDeadLetteredRun() throws Exception {
        configuration.override(ConfigKey.MAX_DEAD_LETTERED_RUNS_PER_PROJECT, "0");
        seedDead(TestGlobals.PROJECT, "old-0", "old-1", "old-2", "old-3");

        deadLetterNow();
        TriggerRunRecovery.sweep();

        assertEquals(5, deadLetteredRunsIn(TestGlobals.PROJECT).size());
    }

    @Test
    public void pendingRunsNeverCountTowardTheCap() throws Exception {
        seedDead(TestGlobals.PROJECT, "old-0", "old-1");
        final var runs = new ArrayList<AdminTriggerRunEntry>();
        for (var index = 0; index < 5; index++) {
            runs.add(TriggerRunIndexTest.run("live-" + index, TriggerRunLog.currentNodeId(), TestGlobals.PROJECT,
                    System.currentTimeMillis(), TriggerRunStatus.PENDING));
        }
        AdminOperationHelper.saveTriggerRuns(runs);

        deadLetterNow();

        assertEquals(3, deadLetteredRunsIn(TestGlobals.PROJECT).size());
        assertEquals(8, TriggerRunLog.pending().size());
    }
}
