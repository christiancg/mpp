package org.ccg.mpp.unit.ops.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.cluster.ScriptRunDirectory;
import org.ccg.mpp.cluster.TriggerRunDirectory;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.admin.ClusterRunOperationHelper;
import org.ccg.mpp.ops.req.CancelScriptRunRequest;
import org.ccg.mpp.ops.req.ListTriggerRunsRequest;
import org.ccg.mpp.ops.req.ResolveTriggerRunRequest;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ClusterRunOperationHelperTest {
    private final ScriptRunDirectory scriptRuns = IocContainer.get(ScriptRunDirectory.class);
    private final TriggerRunDirectory triggerRuns = IocContainer.get(TriggerRunDirectory.class);
    private ClusterConfig scriptRunsConfig;
    private ClusterConfig triggerRunsConfig;

    @BeforeEach
    public void breakTheDirectories() throws Exception {
        TestUtils.standardInitialSetup();
        scriptRunsConfig = TestUtils.getPrivateField(scriptRuns, "clusterConfig", ClusterConfig.class);
        triggerRunsConfig = TestUtils.getPrivateField(triggerRuns, "clusterConfig", ClusterConfig.class);
        TestUtils.setPrivateField(scriptRuns, "clusterConfig", null);
        TestUtils.setPrivateField(triggerRuns, "clusterConfig", null);
    }

    @AfterEach
    public void restoreTheDirectories() throws Exception {
        TestUtils.setPrivateField(scriptRuns, "clusterConfig", scriptRunsConfig);
        TestUtils.setPrivateField(triggerRuns, "clusterConfig", triggerRunsConfig);
        TestUtils.standardTearDown();
    }

    @Test
    public void test_listing_script_runs_answers_its_own_error() {
        assertEquals(ErrorCode.ERROR_LISTING_SCRIPT_RUNS.getCode(),
                ClusterRunOperationHelper.processListScriptRuns().getErrorCode());
    }

    @Test
    public void test_cancelling_a_script_run_answers_its_own_error() {
        final var request = new CancelScriptRunRequest();
        request.setRunId("nosuchrun");
        assertEquals(ErrorCode.ERROR_CANCELLING_SCRIPT_RUN.getCode(),
                ClusterRunOperationHelper.processCancelScriptRun(request).getErrorCode());
    }

    @Test
    public void test_listing_trigger_runs_answers_its_own_error() {
        assertEquals(ErrorCode.ERROR_LISTING_TRIGGER_RUNS.getCode(),
                ClusterRunOperationHelper.processListTriggerRuns(new ListTriggerRunsRequest()).getErrorCode());
    }

    @Test
    public void test_resolving_a_trigger_run_answers_its_own_error() {
        final var request = new ResolveTriggerRunRequest();
        request.setTriggerRunId("nosuchrun");
        request.setDecision(ResolveTriggerRunRequest.DECISION_DISCARD);
        assertEquals(ErrorCode.ERROR_RESOLVING_TRIGGER_RUN.getCode(),
                ClusterRunOperationHelper.processResolveTriggerRun(request).getErrorCode());
    }
}
