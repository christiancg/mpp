package org.ccg.mpp.unit.ops.shared;

import static org.ccg.mpp.test.SharedModuleFixtures.everywhere;
import static org.ccg.mpp.test.SharedModuleFixtures.save;
import static org.ccg.mpp.test.SharedModuleFixtures.sharedWith;
import static org.ccg.mpp.test.SharedModuleFixtures.stored;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.GrantRewrite;
import org.ccg.mpp.ops.admin.RestampedRecords;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.shared.SharedModuleScopes;
import org.ccg.mpp.test.LockHolder;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SharedModuleScopesTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OTHER = "sms_other_project";
    private static final String LIB = "export const one = 1;";

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(OTHER));
    }

    @AfterAll
    static void tearDown() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        SharedModuleFixtures.clear();
        save(sharedWith("both", LIB, PROJECT, OTHER));
        save(sharedWith("only", LIB, PROJECT));
        save(sharedWith("elsewhere", LIB, OTHER));
        save(everywhere("text", LIB));
    }

    private static long stamp(String name) throws Exception {
        return AdminStamp.versionOf(StoredDefinitions.sharedModule(name));
    }

    @Test
    public void test_the_coordinator_prunes_and_restamps_only_the_modules_listing_the_project() throws Exception {
        final var bothStamp = stamp("both");
        final var elsewhereStamp = stamp("elsewhere");
        final var restamped = new RestampedRecords();

        SharedModuleScopes.forDroppedProject(PROJECT, new GrantRewrite.Restamp(restamped));

        assertEquals(List.of(OTHER), stored("both").getProjects());
        assertEquals(List.of(), stored("only").getProjects());
        assertEquals(List.of(OTHER), stored("elsewhere").getProjects());
        assertTrue(stored("text").isAllProjects());
        assertTrue(stamp("both") > bothStamp);
        assertEquals(elsewhereStamp, stamp("elsewhere"));
        assertEquals(List.of(AdminRecordKey.sharedModule("both"), AdminRecordKey.sharedModule("only")),
                restamped.keys().stream().sorted(Comparator.comparing(AdminRecordKey::id)).toList());
        assertEquals(1L, stored("both").getVersion());
    }

    @Test
    public void test_a_replicated_drop_prunes_without_restamping() throws Exception {
        final var bothStamp = stamp("both");

        SharedModuleScopes.forDroppedProject(PROJECT, GrantRewrite.KEEP);

        assertEquals(List.of(OTHER), stored("both").getProjects());
        assertEquals(bothStamp, stamp("both"));
        IocContainer.get(SharedModuleCache.class).remove("both");
        assertEquals(List.of(OTHER), stored("both").getProjects());
    }

    @Test
    public void test_a_module_left_with_no_project_stays_stored() {
        SharedModuleScopes.forDroppedProject(PROJECT, GrantRewrite.KEEP);
        IocContainer.get(SharedModuleCache.class).remove("only");
        assertNotNull(stored("only"));
        assertEquals(List.of(), stored("only").getProjects());
    }

    @Test
    public void test_an_unreadable_module_does_not_stop_the_others_from_being_pruned() throws Exception {
        final var fs = IocContainer.get(FileSystem.class);
        fs.metadataFiles().writeSharedModule("aaa_broken", "not json at all");

        SharedModuleScopes.forDroppedProject(PROJECT, GrantRewrite.KEEP);

        assertEquals(List.of(OTHER), stored("both").getProjects());
        assertEquals(List.of(), stored("only").getProjects());
        final var untouched = fs.metadataFiles().readSharedModule("aaa_broken");
        assertNotNull(untouched);
        assertEquals("not json at all", untouched.strip());
        assertThrows(MetadataReadException.class, () -> stored("aaa_broken"));
    }

    @Test
    public void test_a_held_lock_leaves_the_modules_untouched_and_returns() throws Exception {
        final var configuration = Configuration.getInstance();
        final var locks = IocContainer.get(ResourceLocking.class);
        configuration.override(ConfigKey.REPLICATION_ACK_TIMEOUT_MS, "50");
        try (var holder = new LockHolder()) {
            holder.hold(() -> {
                locks.lock(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
                return true;
            }, () -> locks.release(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER));
            SharedModuleScopes.forDroppedProject(PROJECT, GrantRewrite.KEEP);
        } finally {
            configuration.override(ConfigKey.REPLICATION_ACK_TIMEOUT_MS,
                    ConfigKey.REPLICATION_ACK_TIMEOUT_MS.defaultValue());
        }
        assertEquals(Stream.of(OTHER, PROJECT).sorted().toList(), stored("both").getProjects());
    }
}
