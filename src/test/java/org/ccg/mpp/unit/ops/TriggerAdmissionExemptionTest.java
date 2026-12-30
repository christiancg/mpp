package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.bckg_ops.ScheduleRegistry;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.ScheduleDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScheduleDispatcher;
import org.ccg.mpp.ops.ScriptAdmission;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerAdmissionExemptionTest {
    private static final String OWNER = "exemptowner";
    private static final String OUTPUT_COLL = "exemptOutput";
    private static final Configuration configuration = Configuration.getInstance();
    private static final ScriptAdmission admission = IocContainer.get(ScriptAdmission.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final ScheduleRegistry registry = IocContainer.get(ScheduleRegistry.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        IocContainer.get(FileSystem.class).createCollectionFile(TestGlobals.PROJECT, OUTPUT_COLL);
        AdminOperationHelper.createPageCollections(TestGlobals.PROJECT, OUTPUT_COLL);
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, OUTPUT_COLL));
        TriggerTestSupport.createDefiner(OWNER);
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "schedulesEnabled", false);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        IocContainer.get(ScheduleRegistry.class).clear();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "schedulesEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptInstructionBudget", 10_000_000L);
        TestUtils.setPrivateField(configuration, "scriptTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "scheduleTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "triggerMaxDepth", 3);
        TestUtils.setPrivateField(configuration, "scriptMaxDepth", 200);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        TestUtils.setPrivateField(configuration, "scriptMaxMemoryBytes", 67_108_864L);
        TestUtils.setPrivateField(configuration, "scriptMaxResultBytes", 16_777_216L);
        TestUtils.setPrivateField(configuration, "scriptTimeZone", "UTC");
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 128);
        cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        for (final var name : fs.metadataFiles().listScheduleNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteSchedule(TestGlobals.PROJECT, name);
        }
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeSchedulesForProject(TestGlobals.PROJECT);
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        IocContainer.get(CompiledProcedureCache.class).invalidateProject(TestGlobals.PROJECT);
        registry.clear();
    }

    @AfterEach
    void restoreAdmission() {
        admission.reconfigure(0, 0L);
    }

    private void storeWritingProcedure() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "job",
                "import db from 'db'; import args from 'args'; db.save(db.name, '" + OUTPUT_COLL
                        + "', { _id: args.id, ok: true }); return 'ok';"),
                OWNER);
    }

    private void installTrigger() {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "job",
                        TriggerDefinition.MODE_DOCUMENT, false, true, OWNER, 1L, 1L, 1L, OWNER)));
    }

    private ScheduleRegistry.Entry registerSchedule() throws Exception {
        final var args = new JsonObject();
        args.add("id", new JsonString("schedule-under-saturation"));
        final var definition = new ScheduleDefinition("s", "job", null, 60_000L, args, 0L, true, OWNER, null, 1L, 1L,
                1L, OWNER);
        fs.metadataFiles().writeSchedule(TestGlobals.PROJECT, "s", eJson.toJson(definition.toJsonObject()));
        cache.removeSchedule(TestGlobals.PROJECT, "s");
        registry.reload(TestGlobals.PROJECT);
        return registry.get(TestGlobals.PROJECT, "s");
    }

    private static TriggerEvent event() {
        final var data = new JsonObject();
        data.add("_id", new JsonString("trigger-under-saturation"));
        final var dbEntry = new DbEntry();
        dbEntry.setProjectName(TestGlobals.PROJECT);
        dbEntry.setCollectionName(TestGlobals.COLL);
        dbEntry.set_id("trigger-under-saturation");
        dbEntry.setData(data);
        return new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit", "job", false,
                List.of(dbEntry), OWNER, 0);
    }

    private JsonObject outputRow(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, OUTPUT_COLL);
        request.set_id(id);
        final var response = IocContainer.get(OperationProcessor.class).processMessage(request);
        return response instanceof FindByIdResponse found ? found.getDocument() : null;
    }

    @Test
    public void test_trigger_runs_while_script_permits_are_exhausted() throws Exception {
        storeWritingProcedure();
        installTrigger();
        admission.reconfigure(1, 0L);
        assertTrue(admission.tryAcquire());
        try {
            TriggerDispatcher.dispatch(event());
        } finally {
            admission.release();
        }
        assertNotNull(outputRow("trigger-under-saturation"), "the trigger was dropped by the script cap");
        assertTrue(Objects.requireNonNull(outputRow("trigger-under-saturation")).get("ok").asJsonBoolean().getValue());
        assertEquals(0, admission.getRefused());
    }

    @Test
    public void test_scheduled_run_proceeds_while_saturated() throws Exception {
        storeWritingProcedure();
        admission.reconfigure(1, 0L);
        final var entry = registerSchedule();
        assertTrue(admission.tryAcquire());
        try {
            ScheduleDispatcher.dispatch(entry);
        } finally {
            admission.release();
        }
        assertNotNull(outputRow("schedule-under-saturation"), "the scheduled run was dropped by the script cap");
        assertEquals(0, admission.getRefused());
    }
}
