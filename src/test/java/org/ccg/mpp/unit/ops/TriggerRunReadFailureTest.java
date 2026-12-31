package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.TriggerTestSupport.entry;
import static org.ccg.mpp.test.TriggerTestSupport.pendingRun;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.util.List;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.TriggerRunResolution;
import org.ccg.mpp.ops.admin.ClusterRunOperationHelper;
import org.ccg.mpp.ops.req.ListTriggerRunsRequest;
import org.ccg.mpp.ops.req.ResolveTriggerRunRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class TriggerRunReadFailureTest {
    private String runId;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(Configuration.getInstance(), "triggerRunLogEnabled", true);
        runId = TriggerRunLog.record(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT, TestGlobals.COLL,
                "audit", "audit", EventType.DELETED, false, "alice", 0, System.currentTimeMillis(),
                List.of(entry("doc1", "captured"))));
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static MockedStatic<AdminOperationHelper> failingReads() {
        final var admin = mockStatic(AdminOperationHelper.class, CALLS_REAL_METHODS);
        admin.when(() -> AdminOperationHelper.readTriggerRuns(anyList())).thenThrow(new IOException("bad sector"));
        return admin;
    }

    private OperationResponse resolve(String decision) {
        final var request = new ResolveTriggerRunRequest();
        request.setTriggerRunId(runId);
        request.setDecision(decision);
        return ClusterRunOperationHelper.processResolveTriggerRun(request);
    }

    @Test
    public void test_listing_runs_that_cannot_be_read_fails_instead_of_answering_none() {
        try (var _ = failingReads()) {
            final var failure = assertThrows(IllegalStateException.class, () -> TriggerRunResolution.localRows(null));
            assertTrue(failure.getMessage().contains("bad sector"), failure.getMessage());
            assertEquals(ErrorCode.ERROR_LISTING_TRIGGER_RUNS.getCode(),
                    ClusterRunOperationHelper.processListTriggerRuns(new ListTriggerRunsRequest()).getErrorCode());
        }
        assertEquals(1, TriggerRunResolution.localRows(null).size());
    }

    @Test
    public void test_resolving_a_run_that_cannot_be_read_fails_instead_of_answering_unresolved() {
        try (var _ = failingReads()) {
            assertEquals(ErrorCode.ERROR_RESOLVING_TRIGGER_RUN.getCode(),
                    resolve(ResolveTriggerRunRequest.DECISION_REPLAY).getErrorCode());
        }
    }

    @Test
    public void test_a_discard_that_cannot_delete_the_run_is_not_reported_as_resolved() throws Exception {
        try (var admin = mockStatic(AdminOperationHelper.class, CALLS_REAL_METHODS)) {
            admin.when(() -> AdminOperationHelper.deleteTriggerRuns(anyList())).thenThrow(new IOException("disk full"));
            assertEquals(ErrorCode.ERROR_RESOLVING_TRIGGER_RUN.getCode(),
                    resolve(ResolveTriggerRunRequest.DECISION_DISCARD).getErrorCode());
        }
        assertNotNull(pendingRun(runId));
    }

    @Test
    public void test_an_interrupted_read_keeps_the_interrupt() {
        try (var admin = mockStatic(AdminOperationHelper.class, CALLS_REAL_METHODS)) {
            admin.when(() -> AdminOperationHelper.readTriggerRuns(anyList())).thenThrow(new InterruptedException());
            assertThrows(IllegalStateException.class, () -> TriggerRunResolution.localRows(null));
            assertTrue(Thread.interrupted());
        }
    }
}
