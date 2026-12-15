package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.TriggerTestSupport.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerDispatcherTimeoutTest {
    private static final String OWNER = "waitowner";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TriggerTestSupport.createDefiner(OWNER);
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", 100L);
        TriggerTestSupport.clearTriggersAndProcedures();
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "wait",
                "export default new Promise(r => setTimeout(() => r('ok'), 400));"), OWNER);
    }

    @AfterEach
    void restore() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", ConfigKey.TRIGGER_TIMEOUT_MS.defaultValue());
        TestUtils.setPrivateField(configuration, "triggerMaxTimeoutMs",
                ConfigKey.TRIGGER_MAX_TIMEOUT_MS.defaultValue());
    }

    private void installTrigger(long timeoutMs) {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("wait", new LinkedHashSet<>(Set.of(EventType.CREATED)), "wait",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_AFTER, false, timeoutMs, true, OWNER,
                        1L, 1L, 1L, OWNER)));
    }

    private long failuresOfOneRun() {
        final var failedBefore = triggerExecutor.getFailed();
        TriggerDispatcher.dispatch(new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "wait",
                "wait", false, List.of(entry("w-1")), OWNER, 0));
        return triggerExecutor.getFailed() - failedBefore;
    }

    @Test
    public void test_trigger_without_timeout_uses_triggerTimeoutMs() {
        installTrigger(0);
        assertEquals(1, failuresOfOneRun());
    }

    @Test
    public void test_trigger_timeout_overrides_default() {
        installTrigger(5_000);
        assertEquals(0, failuresOfOneRun());
    }

    @Test
    public void test_trigger_timeout_is_capped_by_ceiling_lowered_after_save() throws Exception {
        installTrigger(5_000);
        TestUtils.setPrivateField(configuration, "triggerMaxTimeoutMs", 100L);
        assertEquals(1, failuresOfOneRun());
    }
}
