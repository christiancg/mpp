package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.bckg_ops.ScheduleRegistry;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScheduleOperationHelper;
import org.ccg.mpp.ops.req.DeleteProcedureRequest;
import org.ccg.mpp.ops.req.DeleteScheduleRequest;
import org.ccg.mpp.ops.req.ListSchedulesRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveScheduleRequest;
import org.ccg.mpp.ops.resp.ListSchedulesResponse;
import org.ccg.mpp.ops.resp.SaveScheduleResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ScheduleOperationHelperTest {
    private static final String ACTOR = "alice";
    private static final String PROCEDURE = "rollup";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final ScheduleRegistry registry = IocContainer.get(ScheduleRegistry.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "schedulesEnabled", false);
        IocContainer.get(ScheduleRegistry.class).clear();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "schedulesEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        TestUtils.setPrivateField(configuration, "maxSchedulesPerProject", 100);
        TestUtils.setPrivateField(configuration, "scriptTimeZone", "UTC");
        for (final var name : fs.metadataFiles().listScheduleNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteSchedule(TestGlobals.PROJECT, name);
        }
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeSchedulesForProject(TestGlobals.PROJECT);
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        registry.clear();
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, PROCEDURE, "return 1;"),
                ACTOR);
    }

    private static SaveScheduleRequest intervalRequest(String name) {
        final var request = new SaveScheduleRequest(TestGlobals.PROJECT, name, PROCEDURE);
        request.setIntervalMs(2000L);
        return request;
    }

    private static SaveScheduleRequest cronRequest(String name, String cron) {
        final var request = new SaveScheduleRequest(TestGlobals.PROJECT, name, PROCEDURE);
        request.setCron(cron);
        return request;
    }

    @Test
    public void test_a_cron_that_can_never_occur_is_refused() throws Exception {
        final var response = ScheduleOperationHelper.executeSave(cronRequest("impossible", "0 0 31 4 *"), ACTOR);

        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(), response.getErrorCode(),
                "April has thirty days, so the schedule would report success and silently never fire");
    }

    @Test
    public void test_a_distant_but_reachable_cron_is_accepted() throws Exception {
        assertInstanceOf(SaveScheduleResponse.class,
                ScheduleOperationHelper.executeSave(cronRequest("leap", "0 0 29 2 *"), ACTOR),
                "February 29 falls within the search horizon");
    }

    @Test
    public void cronFasterThanMinimumRefused() throws Exception {
        TestUtils.setPrivateField(configuration, "scheduleMinIntervalMs", 120_000L);
        try {
            assertEquals(ErrorCode.SCHEDULE_INTERVAL_TOO_SMALL.getCode(), ScheduleOperationHelper
                    .executeSave(cronRequest("every_minute", "* * * * *"), ACTOR).getErrorCode());
            assertEquals(ErrorCode.SCHEDULE_INTERVAL_TOO_SMALL.getCode(),
                    ScheduleOperationHelper.executeSave(cronRequest("close_pair", "0,1 9 * * *"), ACTOR).getErrorCode(),
                    "two fires a minute apart are refused whenever the schedule is saved");
            assertEquals(
                    ErrorCode.SCHEDULE_INTERVAL_TOO_SMALL.getCode(), ScheduleOperationHelper
                            .executeSave(cronRequest("across_midnight", "0,59 0,23 * * *"), ACTOR).getErrorCode(),
                    "23:59 and the next day's 00:00 are a minute apart too");
            assertInstanceOf(SaveScheduleResponse.class,
                    ScheduleOperationHelper.executeSave(cronRequest("every_five", "*/5 * * * *"), ACTOR));
            assertInstanceOf(SaveScheduleResponse.class,
                    ScheduleOperationHelper.executeSave(cronRequest("weekly", "0 9 * * 1"), ACTOR));
        } finally {
            TestUtils.setPrivateField(configuration, "scheduleMinIntervalMs",
                    ConfigKey.SCHEDULE_MIN_INTERVAL_MS.defaultValue());
        }
    }

    private SaveScheduleResponse save(SaveScheduleRequest request) throws Exception {
        final var response = ScheduleOperationHelper.executeSave(request, ACTOR);
        assertInstanceOf(SaveScheduleResponse.class, response, response.getMessage());
        return (SaveScheduleResponse) response;
    }

    @Test
    public void test_save_persists_and_caches() throws Exception {
        final var args = new JsonObject();
        args.add("days", new JsonNumber(1));
        final var request = cronRequest("nightly", "0 3 * * *");
        request.setArgs(args);
        request.setDescription("daily rollup");
        assertEquals(1L, save(request).getVersion());

        final var stored = cache.getSchedule(TestGlobals.PROJECT, "nightly");
        assertNotNull(stored);
        assertEquals(PROCEDURE, stored.getProcedureName());
        assertEquals("0 3 * * *", stored.getCron());
        assertEquals(ACTOR, stored.getDefiner());
        assertEquals("daily rollup", stored.getDescription());
        assertEquals(1, stored.getArgs().get("days").asJsonNumber().getValue().intValue());
        assertNotNull(registry.get(TestGlobals.PROJECT, "nightly"));
    }

    @Test
    public void test_save_bumps_the_version() throws Exception {
        assertEquals(1L, save(intervalRequest("s")).getVersion());
        assertEquals(2L, save(intervalRequest("s")).getVersion());
        assertEquals(2L, cache.getSchedule(TestGlobals.PROJECT, "s").getVersion());
    }

    @Test
    public void test_save_is_rejected_when_schedules_are_disabled() throws Exception {
        TestUtils.setPrivateField(configuration, "schedulesEnabled", false);
        final var response = ScheduleOperationHelper.executeSave(intervalRequest("s"), ACTOR);
        assertEquals(OperationStatus.FORBIDDEN, response.getStatus());
        assertEquals(ErrorCode.SCHEDULES_DISABLED.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE_SCHEDULE, response.getType());
    }

    @Test
    public void test_save_rejects_an_unknown_project() throws Exception {
        final var request = new SaveScheduleRequest("missingProject", "s", PROCEDURE);
        request.setIntervalMs(1000L);
        final var response = ScheduleOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_an_unknown_procedure() throws Exception {
        final var request = new SaveScheduleRequest(TestGlobals.PROJECT, "s", "nope");
        request.setIntervalMs(1000L);
        final var response = ScheduleOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_both_cron_and_interval() throws Exception {
        final var request = cronRequest("s", "0 3 * * *");
        request.setIntervalMs(1000L);
        final var response = ScheduleOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_neither_cron_nor_interval() throws Exception {
        final var response = ScheduleOperationHelper
                .executeSave(new SaveScheduleRequest(TestGlobals.PROJECT, "s", PROCEDURE), ACTOR);
        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_a_malformed_cron() throws Exception {
        final var response = ScheduleOperationHelper.executeSave(cronRequest("s", "not a cron"), ACTOR);
        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(), response.getErrorCode());
        assertNull(cache.getSchedule(TestGlobals.PROJECT, "s"));
    }

    @Test
    public void test_save_rejects_a_negative_timeout() throws Exception {
        final var request = intervalRequest("s");
        request.setTimeoutMs(-1L);
        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(),
                ScheduleOperationHelper.executeSave(request, ACTOR).getErrorCode());
    }

    @Test
    public void test_save_rejects_past_the_project_cap() throws Exception {
        TestUtils.setPrivateField(configuration, "maxSchedulesPerProject", 1);
        save(intervalRequest("one"));
        final var response = ScheduleOperationHelper.executeSave(intervalRequest("two"), ACTOR);
        assertEquals(ErrorCode.TOO_MANY_SCHEDULES.getCode(), response.getErrorCode());
        assertEquals(2L, save(intervalRequest("one")).getVersion());
    }

    @Test
    public void test_save_honours_if_version() throws Exception {
        save(intervalRequest("s"));
        final var stale = intervalRequest("s");
        stale.setIfVersion(5L);
        assertEquals(ErrorCode.DEFINITION_VERSION_CONFLICT.getCode(),
                ScheduleOperationHelper.executeSave(stale, ACTOR).getErrorCode());
        final var current = intervalRequest("s");
        current.setIfVersion(1L);
        assertEquals(2L, save(current).getVersion());
    }

    @Test
    public void test_delete_is_idempotent_and_refreshes_the_registry() throws Exception {
        save(intervalRequest("s"));
        assertNotNull(registry.get(TestGlobals.PROJECT, "s"));
        assertEquals(OperationStatus.OK, ScheduleOperationHelper
                .executeDelete(new DeleteScheduleRequest(TestGlobals.PROJECT, "s"), ACTOR).getStatus());
        assertNull(cache.getSchedule(TestGlobals.PROJECT, "s"));
        assertNull(registry.get(TestGlobals.PROJECT, "s"));
        assertEquals(OperationStatus.OK, ScheduleOperationHelper
                .executeDelete(new DeleteScheduleRequest(TestGlobals.PROJECT, "s"), ACTOR).getStatus());
    }

    @Test
    public void test_delete_rejects_an_unknown_project_and_a_disabled_feature() throws Exception {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), ScheduleOperationHelper
                .executeDelete(new DeleteScheduleRequest("missingProject", "s"), ACTOR).getErrorCode());
        TestUtils.setPrivateField(configuration, "schedulesEnabled", false);
        assertEquals(ErrorCode.SCHEDULES_DISABLED.getCode(), ScheduleOperationHelper
                .executeDelete(new DeleteScheduleRequest(TestGlobals.PROJECT, "s"), ACTOR).getErrorCode());
    }

    @Test
    public void test_deleting_a_procedure_referenced_by_a_schedule_is_refused() throws Exception {
        save(intervalRequest("s"));
        final var response = ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, PROCEDURE), ACTOR);
        assertEquals(ErrorCode.INVALID_SCHEDULE.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("'s'"), response.getMessage());
        assertNotNull(cache.getProcedure(TestGlobals.PROJECT, PROCEDURE));

        ScheduleOperationHelper.executeDelete(new DeleteScheduleRequest(TestGlobals.PROJECT, "s"), ACTOR);
        assertEquals(OperationStatus.OK, ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, PROCEDURE), ACTOR).getStatus());
    }

    @Test
    public void test_list_returns_summaries_with_next_run_at() throws Exception {
        save(cronRequest("nightly", "0 3 * * *"));
        final var response = ScheduleOperationHelper.executeList(new ListSchedulesRequest(TestGlobals.PROJECT));
        assertInstanceOf(ListSchedulesResponse.class, response);
        final var schedules = ((ListSchedulesResponse) response).getSchedules();
        assertEquals(1, schedules.size());
        final var summary = schedules.getFirst();
        assertFalse(summary.has("args"));
        assertEquals("nightly", summary.get("name").asJsonString().getValue());
        assertTrue(summary.get("nextRunAt").asJsonNumber().getValue().longValue() > System.currentTimeMillis());
    }

    @Test
    public void test_include_args_lists_args() throws Exception {
        final var request = intervalRequest("weekly");
        final var args = new JsonObject();
        args.add("limit", new JsonNumber(7));
        request.setArgs(args);
        save(request);
        final var list = new ListSchedulesRequest(TestGlobals.PROJECT);
        list.setIncludeArgs(true);

        final var listed = ((ListSchedulesResponse) ScheduleOperationHelper.executeList(list)).getSchedules();

        assertEquals(args, listed.getFirst().get("args"));
        assertTrue(listed.getFirst().has("nextRunAt"));
    }

    @Test
    public void test_default_listing_omits_args() throws Exception {
        final var request = intervalRequest("weekly");
        final var args = new JsonObject();
        args.add("limit", new JsonNumber(7));
        request.setArgs(args);
        save(request);

        final var listed = ((ListSchedulesResponse) ScheduleOperationHelper
                .executeList(new ListSchedulesRequest(TestGlobals.PROJECT))).getSchedules();

        assertFalse(listed.getFirst().has("args"));
    }

    @Test
    public void test_list_on_an_unknown_project_and_a_disabled_feature() throws Exception {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                ScheduleOperationHelper.executeList(new ListSchedulesRequest("missingProject")).getErrorCode());
        TestUtils.setPrivateField(configuration, "schedulesEnabled", false);
        assertEquals(ErrorCode.SCHEDULES_DISABLED.getCode(),
                ScheduleOperationHelper.executeList(new ListSchedulesRequest(TestGlobals.PROJECT)).getErrorCode());
    }

}
