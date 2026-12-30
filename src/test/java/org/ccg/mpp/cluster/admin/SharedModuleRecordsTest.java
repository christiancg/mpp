package org.ccg.mpp.cluster.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.data.SharedModuleDefinition.Audit;
import org.ccg.mpp.data.SharedModuleDefinition.Scope;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.req.DeleteSharedModuleRequest;
import org.ccg.mpp.ops.req.SaveSharedModuleRequest;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SharedModuleRecordsTest extends AdminRecordTestBase {
    private static final String RECORD_ID = "shared_module||postgres";
    private static final AdminRecordKey KEY = AdminRecordKey.sharedModule("postgres");
    private final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);
    private final CompiledProcedureCache compiled = IocContainer.get(CompiledProcedureCache.class);

    @BeforeEach
    void clearModules() throws Exception {
        SharedModuleFixtures.clear();
    }

    @AfterEach
    void forgetModules() throws Exception {
        SharedModuleFixtures.clear();
    }

    private static AdminRecord module(String source, long version) {
        final var body = new SharedModuleDefinition("postgres", source, null, true,
                Scope.of(List.of(TestGlobals.PROJECT)), new Audit(1L, 0L, 0L, "admin")).toJsonObject();
        body.addProperty("writeVersion", Long.toString(version));
        return new AdminRecord(KEY, version, body);
    }

    @Test
    public void test_a_replicated_module_is_stored_cached_and_listed_as_a_record() throws Exception {
        AdminRecordMerge.apply(List.of(module("export const one = 1;", clock.next())), true);

        assertNotNull(sharedModules.get("postgres"));
        assertNotNull(fs.metadataFiles().readSharedModule("postgres"));
        assertTrue(AdminRecords.all().stream().anyMatch(record -> record.key().equals(KEY)));
        assertEquals("export const one = 1;",
                Objects.requireNonNull(AdminRecords.live(KEY)).body().get("source").asJsonString().getValue());
    }

    @Test
    public void test_a_newer_record_replaces_the_cached_and_compiled_module() {
        AdminRecordMerge.apply(List.of(module("export const one = 1;", clock.next())), true);
        compiled.getShared("postgres", 1L, "export const one = 1;");
        final var before = compiled.size();

        AdminRecordMerge.apply(List.of(module("export const one = 2;", clock.next())), true);

        assertEquals("export const one = 2;", sharedModules.get("postgres").getSource());
        assertTrue(compiled.size() < before);
    }

    @Test
    public void test_a_replicated_tombstone_removes_the_module() throws Exception {
        AdminRecordMerge.apply(List.of(module("export const one = 1;", clock.next())), true);

        AdminRecordMerge.apply(List.of(tombstone(KEY, clock.next())), true);

        assertNull(sharedModules.get("postgres"));
        assertNull(fs.metadataFiles().readSharedModule("postgres"));
    }

    @Test
    public void test_a_module_needs_no_project_to_install() {
        assertTrue(AdminRecordMerge.apply(List.of(module("export const one = 1;", clock.next())), true).complete());
    }

    @Test
    public void test_a_shared_module_record_name_is_validated() {
        assertEquals(KEY, AdminRecordNames.parse(RECORD_ID));
        assertNull(AdminRecordNames.parse("shared_module|" + TestGlobals.PROJECT + "|postgres"));
        assertNull(AdminRecordNames.parse("shared_module||../x"));
        assertNull(AdminRecordNames.parse("shared_module||ab"));
    }

    @Test
    public void test_saving_and_deleting_name_the_record_they_touch() {
        assertEquals(List.of(KEY), AdminRecordKey.touchedBy(new SaveSharedModuleRequest("postgres", "1")));
        assertEquals(List.of(KEY), AdminRecordKey.touchedBy(new DeleteSharedModuleRequest("postgres")));
        assertEquals(KEY, AdminRecordKey.parse(RECORD_ID));
    }

    @Test
    public void test_unversioned_definitions_are_restamped_into_their_own_files() throws Exception {
        final var eJson = IocContainer.get(EJson.class);
        final var serving = new StaticMountDefinition.Serving("/", "/public", "index.html", null, null, false);
        final var mount = new StaticMountDefinition("site", serving, true, "alice", null, 1L, 0L, 0L, "alice");
        fs.metadataFiles().writeStaticMount(TestGlobals.PROJECT, "site", eJson.toJson(mount.toJsonObject()));
        final var shared = new SharedModuleDefinition("postgres", "export const one = 1;", null, true,
                Scope.everyProject(), new Audit(1L, 0L, 0L, "admin"));
        fs.metadataFiles().writeSharedModule("postgres", eJson.toJson(shared.toJsonObject()));

        AdminRecords.stampUnversioned();

        assertTrue(AdminStamp.versionOf(StoredDefinitions.staticMount(TestGlobals.PROJECT, "site")) > 0);
        assertTrue(AdminStamp.versionOf(StoredDefinitions.sharedModule("postgres")) > 0);
        assertNull(fs.metadataFiles().readMiddleware(TestGlobals.PROJECT, "site"));
        fs.metadataFiles().deleteStaticMount(TestGlobals.PROJECT, "site");
        cache.removeStaticMount(TestGlobals.PROJECT, "site");
    }
}
