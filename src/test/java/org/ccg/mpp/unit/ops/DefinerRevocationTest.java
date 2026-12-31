package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.ScheduleRegistry;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.EntrypointDefinition;
import org.ccg.mpp.data.MiddlewareDefinition;
import org.ccg.mpp.data.MiddlewareMatch;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.data.ScheduleDefinition;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.DefinerRevocation;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.RestampedRecords;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.req.ChangePermissionsRequest;
import org.ccg.mpp.ops.req.DeleteUserRequest;
import org.ccg.mpp.ops.req.SetProjectOwnersRequest;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DefinerRevocationTest {
    private static final String DEFINER = "revokeddefiner";
    private static final String OTHER = "otherdefiner";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final ScheduleRegistry registry = IocContainer.get(ScheduleRegistry.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(ScheduleRegistry.class).clear();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "schedulesEnabled", true);
        TriggerTestSupport.clearTriggersAndProcedures();
        for (final var name : fs.metadataFiles().listScheduleNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteSchedule(TestGlobals.PROJECT, name);
        }
        cache.removeSchedulesForProject(TestGlobals.PROJECT);
        registry.clear();
        grant(DEFINER, true);
        grant(OTHER, true);
    }

    @AfterEach
    void restoreOwners() throws Exception {
        AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of());
    }

    private static ChangePermissionsRequest withoutScriptRun(String username) {
        final var change = new ChangePermissionsRequest();
        change.setUsername(username);
        change.setAdmin(false);
        change.setGlobalPermissions(new HashSet<>());
        change.setProjectPermissions(new HashMap<>(java.util.Map.of(TestGlobals.PROJECT, PermissionLevel.READ_WRITE)));
        change.setCollectionPermissions(new HashMap<>());
        change.setScriptPermissions(new HashMap<>());
        return change;
    }

    private static void grant(String username, boolean mayRun) throws Exception {
        final var projectPermissions = new HashMap<String, PermissionLevel>();
        projectPermissions.put(TestGlobals.PROJECT, PermissionLevel.READ_WRITE);
        final var scriptPermissions = new HashMap<String, ScriptPermissionLevel>();
        scriptPermissions.put(TestGlobals.PROJECT, mayRun ? ScriptPermissionLevel.RUN : ScriptPermissionLevel.NONE);
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(username, "hash", false, new HashSet<>(),
                projectPermissions, new HashMap<>(), scriptPermissions));
    }

    private static TriggerDefinition trigger(String name, String definer, boolean enabled) {
        return new TriggerDefinition(name, new LinkedHashSet<>(Set.of(EventType.CREATED)), "job",
                TriggerDefinition.MODE_DOCUMENT, false, enabled, definer, 1L, 1L, 1L, definer);
    }

    private void installTriggers(TriggerDefinition... triggers) {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL, List.of(triggers));
    }

    private void installSchedule(String name, String definer) throws Exception {
        final var definition = new ScheduleDefinition(name, "job", null, 60_000L, null, 0L, true, definer, null, 1L, 1L,
                1L, definer);
        fs.metadataFiles().writeSchedule(TestGlobals.PROJECT, name, eJson.toJson(definition.toJsonObject()));
        cache.removeSchedule(TestGlobals.PROJECT, name);
    }

    private TriggerDefinition storedTrigger(String name) {
        return cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(trigger -> trigger.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    public void test_a_revoked_definers_trigger_is_disabled_and_restamped() throws Exception {
        installTriggers(trigger("audit", DEFINER, true));
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forDefiner(DEFINER, restamped);

        final var stored = storedTrigger("audit");
        assertFalse(stored.isEnabled());
        assertTrue(stored.getDisabledReason().contains("script RUN on project"), stored.getDisabledReason());
        assertTrue(fs.metadataFiles().readTriggers(TestGlobals.PROJECT, TestGlobals.COLL).contains("disabledReason"));
        assertEquals(List.of(AdminRecordKey.triggers(TestGlobals.PROJECT, TestGlobals.COLL)), restamped.keys());
    }

    @Test
    public void test_a_revoked_definers_schedule_is_disabled_and_restamped() throws Exception {
        installSchedule("nightly", DEFINER);
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forDefiner(DEFINER, restamped);

        final var stored = cache.getSchedule(TestGlobals.PROJECT, "nightly");
        assertFalse(stored.isEnabled());
        assertTrue(stored.getDisabledReason().contains("script RUN on project"), stored.getDisabledReason());
        assertEquals(List.of(AdminRecordKey.schedule(TestGlobals.PROJECT, "nightly")), restamped.keys());
    }

    @Test
    public void test_other_definers_definitions_are_untouched() throws Exception {
        installTriggers(trigger("mine", DEFINER, true), trigger("theirs", OTHER, true));
        installSchedule("theirs", OTHER);
        grant(DEFINER, false);
        grant(OTHER, false);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forDefiner(DEFINER, restamped);

        assertFalse(storedTrigger("mine").isEnabled());
        assertTrue(storedTrigger("theirs").isEnabled(), "only the changed user's definitions are re-checked");
        assertTrue(cache.getSchedule(TestGlobals.PROJECT, "theirs").isEnabled());
    }

    @Test
    public void test_a_definer_who_still_holds_rights_keeps_its_definitions() throws Exception {
        installTriggers(trigger("audit", DEFINER, true));
        installSchedule("nightly", DEFINER);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forDefiner(DEFINER, restamped);

        assertTrue(storedTrigger("audit").isEnabled());
        assertTrue(cache.getSchedule(TestGlobals.PROJECT, "nightly").isEnabled());
        assertTrue(restamped.keys().isEmpty());
    }

    @Test
    public void test_an_already_disabled_definition_is_not_rewritten() throws Exception {
        installTriggers(trigger("audit", DEFINER, false));
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forDefiner(DEFINER, restamped);

        assertEquals(1L, storedTrigger("audit").getVersion());
        assertTrue(restamped.keys().isEmpty());
    }

    @Test
    public void test_owner_removal_rechecks_every_definer_in_that_project() throws Exception {
        installTriggers(trigger("mine", DEFINER, true), trigger("theirs", OTHER, true));
        installSchedule("theirs", OTHER);
        grant(DEFINER, false);
        grant(OTHER, false);
        final var restamped = new RestampedRecords();

        DefinerRevocation.forProject(TestGlobals.PROJECT, restamped);

        assertFalse(storedTrigger("mine").isEnabled());
        assertFalse(storedTrigger("theirs").isEnabled());
        assertFalse(cache.getSchedule(TestGlobals.PROJECT, "theirs").isEnabled());
        assertEquals(List.of(AdminRecordKey.triggers(TestGlobals.PROJECT, TestGlobals.COLL),
                AdminRecordKey.schedule(TestGlobals.PROJECT, "theirs")), restamped.keys());
    }

    @Test
    public void test_an_unreadable_schedule_folder_is_logged_and_the_sweep_continues() throws Exception {
        installTriggers(trigger("audit", DEFINER, true));
        grant(DEFINER, false);
        final var schedulesFolder = Path.of(TestGlobals.PATH, TestGlobals.PROJECT, Globals.SCHEDULES_FOLDER);
        if (Files.exists(schedulesFolder)) {
            TestUtils.deleteFolder(schedulesFolder.toFile());
        }
        Files.writeString(schedulesFolder, "not a directory");
        final var restamped = new RestampedRecords();
        try {
            DefinerRevocation.forDefiner(DEFINER, restamped);
        } finally {
            Files.delete(schedulesFolder);
        }

        assertFalse(storedTrigger("audit").isEnabled(), "the triggers are still re-checked");
        assertEquals(List.of(AdminRecordKey.triggers(TestGlobals.PROJECT, TestGlobals.COLL)), restamped.keys());
    }

    @Test
    public void test_change_permissions_disables_the_definers_triggers() {
        installTriggers(trigger("audit", DEFINER, true));
        final var restamped = new RestampedRecords();

        final var response = UserOperationHelper.processChangePermissions(withoutScriptRun(DEFINER), restamped);

        assertEquals(OperationStatus.OK, response.getStatus());
        assertFalse(storedTrigger("audit").isEnabled());
        assertTrue(restamped.keys().contains(AdminRecordKey.triggers(TestGlobals.PROJECT, TestGlobals.COLL)));
    }

    @Test
    public void test_delete_user_disables_the_definers_triggers() {
        installTriggers(trigger("audit", OTHER, true));
        final var delete = new DeleteUserRequest();
        delete.setUsername(OTHER);
        final var restamped = new RestampedRecords();

        final var response = UserOperationHelper.processDeleteUser(delete, restamped);

        assertEquals(OperationStatus.OK, response.getStatus());
        final var stored = storedTrigger("audit");
        assertFalse(stored.isEnabled());
        assertTrue(stored.getDisabledReason().contains("no longer exists"), stored.getDisabledReason());
        assertTrue(restamped.keys().contains(AdminRecordKey.triggers(TestGlobals.PROJECT, TestGlobals.COLL)));
    }

    @Test
    public void test_a_refused_change_does_not_sweep() {
        installTriggers(trigger("audit", "ghostdefiner", true));
        final var restamped = new RestampedRecords();

        final var response = UserOperationHelper.processChangePermissions(withoutScriptRun("ghostdefiner"), restamped);

        assertEquals(OperationStatus.NOT_FOUND, response.getStatus());
        assertTrue(storedTrigger("audit").isEnabled(), "a refused change re-checks nothing");
        assertTrue(restamped.keys().isEmpty());
    }

    @Test
    public void test_removing_an_owner_disables_the_triggers_only_ownership_allowed() throws Exception {
        AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of(DEFINER));
        grant(DEFINER, false);
        installTriggers(trigger("audit", DEFINER, true));
        final var owners = new SetProjectOwnersRequest(TestGlobals.PROJECT);
        owners.setOwners(List.of(OTHER));

        final var response = IocContainer.get(OperationProcessor.class).processMessage(owners);

        assertEquals(OperationStatus.OK, response.getStatus());
        assertFalse(storedTrigger("audit").isEnabled());
    }

    @Test
    public void test_a_before_trigger_is_never_disabled_by_a_revocation() {
        final var trigger = new TriggerDefinition("trigger", new LinkedHashSet<>(Set.of(EventType.CREATED)), "job",
                TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, DEFINER, 1L, 1L, 1L,
                DEFINER);
        installTriggers(trigger);
        final var restamped = new RestampedRecords();

        UserOperationHelper.processChangePermissions(withoutScriptRun(DEFINER), restamped);

        assertTrue(storedTrigger("trigger").isEnabled(), "before triggers are not re-checked against their definer");
        assertTrue(restamped.keys().isEmpty());
    }

    @Test
    public void test_a_revoked_definers_entrypoint_is_disabled_and_restamped() throws Exception {
        final var definition = new EntrypointDefinition("read", "GET", "/read", "job", 0L, true, DEFINER, null, 1L, 1L,
                1L, DEFINER);
        fs.metadataFiles().writeEntrypoint(TestGlobals.PROJECT, "read", eJson.toJson(definition.toJsonObject()));
        cache.removeEntrypoint(TestGlobals.PROJECT, "read");
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        try {
            DefinerRevocation.forDefiner(DEFINER, restamped);

            final var stored = cache.getEntrypoint(TestGlobals.PROJECT, "read");
            assertFalse(stored.isEnabled());
            assertTrue(stored.getDisabledReason().contains("script RUN on project"), stored.getDisabledReason());
            assertEquals(List.of(AdminRecordKey.entrypoint(TestGlobals.PROJECT, "read")), restamped.keys());
        } finally {
            fs.metadataFiles().deleteEntrypoint(TestGlobals.PROJECT, "read");
            cache.removeEntrypoint(TestGlobals.PROJECT, "read");
        }
    }

    @Test
    public void test_a_revoked_definers_middleware_is_disabled_and_restamped() throws Exception {
        final var definition = new MiddlewareDefinition("auth", MiddlewarePhase.INGRESS, 0, MiddlewareMatch.EVERYTHING,
                "job", 0L, true, DEFINER, null).stamped(1L, 1L, 1L, DEFINER);
        fs.metadataFiles().writeMiddleware(TestGlobals.PROJECT, "auth", eJson.toJson(definition.toJsonObject()));
        cache.removeMiddleware(TestGlobals.PROJECT, "auth");
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        try {
            DefinerRevocation.forDefiner(DEFINER, restamped);

            final var stored = cache.getMiddleware(TestGlobals.PROJECT, "auth");
            assertTrue(stored.isRevoked());
            assertTrue(stored.getDisabledReason().contains("script RUN on project"), stored.getDisabledReason());
            assertEquals(List.of(AdminRecordKey.middleware(TestGlobals.PROJECT, "auth")), restamped.keys());
        } finally {
            fs.metadataFiles().deleteMiddleware(TestGlobals.PROJECT, "auth");
            cache.removeMiddleware(TestGlobals.PROJECT, "auth");
            IocContainer.get(MiddlewareChains.class).forgetProject(TestGlobals.PROJECT);
        }
    }

    @Test
    public void test_a_definer_who_lost_read_has_their_mount_disabled_and_restamped() throws Exception {
        final var serving = new StaticMountDefinition.Serving("/site", "/public", "index.html", null, "no-cache",
                false);
        final var definition = new StaticMountDefinition("site", serving, true, DEFINER, null, 1L, 1L, 1L, DEFINER);
        fs.metadataFiles().writeStaticMount(TestGlobals.PROJECT, "site", eJson.toJson(definition.toJsonObject()));
        cache.removeStaticMount(TestGlobals.PROJECT, "site");
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry(DEFINER, "h", false, Set.of(), new HashMap<>(), new HashMap<>()));
        final var restamped = new RestampedRecords();

        try {
            DefinerRevocation.forDefiner(DEFINER, restamped);

            final var stored = cache.getStaticMount(TestGlobals.PROJECT, "site");
            assertFalse(stored.isEnabled());
            assertTrue(stored.getDisabledReason().contains("READ on project"), stored.getDisabledReason());
            assertEquals(List.of(AdminRecordKey.staticMount(TestGlobals.PROJECT, "site")), restamped.keys());
        } finally {
            fs.metadataFiles().deleteStaticMount(TestGlobals.PROJECT, "site");
            cache.removeStaticMount(TestGlobals.PROJECT, "site");
            IocContainer.get(MountTable.class).forgetProject(TestGlobals.PROJECT);
        }
    }

    @Test
    public void test_a_definer_who_lost_run_has_their_service_disabled_and_restamped() throws Exception {
        final var body = new JsonObject();
        body.add("source", new JsonString("export function query() { return 1; }"));
        body.add("definer", new JsonString(DEFINER));
        final var service = new ResourceDefinition("pgPool", ResourceDefinition.SERVICE, true, null, body, 1L, 1L, 1L,
                DEFINER);
        final var config = new ResourceDefinition("flags", ResourceDefinition.CONFIG, true, null, new JsonObject(), 1L,
                1L, 1L, DEFINER);
        fs.metadataFiles().writeResource(TestGlobals.PROJECT, "pgPool", eJson.toJson(service.toJsonObject()));
        fs.metadataFiles().writeResource(TestGlobals.PROJECT, "flags", eJson.toJson(config.toJsonObject()));
        final var resources = IocContainer.get(ResourceCache.class);
        resources.remove(TestGlobals.PROJECT, "pgPool");
        resources.remove(TestGlobals.PROJECT, "flags");
        grant(DEFINER, false);
        final var restamped = new RestampedRecords();

        try {
            DefinerRevocation.forDefiner(DEFINER, restamped);

            final var stored = resources.get(TestGlobals.PROJECT, "pgPool");
            assertFalse(stored.isEnabled());
            assertTrue(stored.getDisabledReason().contains("script RUN on project"), stored.getDisabledReason());
            assertTrue(resources.get(TestGlobals.PROJECT, "flags").isEnabled(), "a config has no definer to revoke");
            assertEquals(List.of(AdminRecordKey.resource(TestGlobals.PROJECT, "pgPool")), restamped.keys());
        } finally {
            for (final var name : List.of("pgPool", "flags")) {
                fs.metadataFiles().deleteResource(TestGlobals.PROJECT, name);
                resources.remove(TestGlobals.PROJECT, name);
            }
        }
    }
}
