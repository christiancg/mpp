package org.ccg.mpp.cluster.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.req.DeleteStaticMountRequest;
import org.ccg.mpp.ops.req.SaveStaticMountRequest;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class StaticMountRecordsTest extends AdminRecordTestBase {
    private static final String RECORD_ID = "static_mount|" + TestGlobals.PROJECT + "|site";
    private final MountTable mountTable = IocContainer.get(MountTable.class);

    @AfterEach
    void forgetMounts() {
        mountTable.forgetProject(TestGlobals.PROJECT);
    }

    private static AdminRecord mount(String prefix, long version) {
        return mount(prefix, "no-cache", version);
    }

    private static AdminRecord mount(String prefix, String cacheControl, long version) {
        final var serving = new StaticMountDefinition.Serving(prefix, "/public", "index.html", null, cacheControl,
                false);
        final var body = new StaticMountDefinition("site", serving, true, "alice", null, 1L, 0L, 0L, "alice")
                .toJsonObject();
        body.addProperty("writeVersion", Long.toString(version));
        return new AdminRecord(AdminRecordKey.staticMount(TestGlobals.PROJECT, "site"), version, body);
    }

    @Test
    public void test_a_replicated_mount_is_stored_cached_and_served() throws Exception {
        AdminRecordMerge.apply(List.of(mount("/shop", clock.next())), true);

        assertNotNull(cache.getStaticMount(TestGlobals.PROJECT, "site"));
        assertNotNull(fs.metadataFiles().readStaticMount(TestGlobals.PROJECT, "site"));
        assertEquals("site", mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")).mount().getName());
        final var key = AdminRecordKey.staticMount(TestGlobals.PROJECT, "site");
        assertTrue(AdminRecords.all().stream().anyMatch(record -> record.key().equals(key)));
        assertEquals("/shop",
                Objects.requireNonNull(AdminRecords.live(key)).body().get("pathPrefix").asJsonString().getValue());
    }

    @Test
    public void test_a_newer_record_moves_the_prefix() {
        AdminRecordMerge.apply(List.of(mount("/shop", clock.next())), true);
        AdminRecordMerge.apply(List.of(mount("/store", clock.next())), true);

        assertEquals("/store", cache.getStaticMount(TestGlobals.PROJECT, "site").getPathPrefix());
        assertNull(mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")));
        assertNotNull(mountTable.match(TestGlobals.PROJECT, List.of("store", "a.css")));
    }

    @Test
    public void test_a_replicated_tombstone_removes_the_mount() throws Exception {
        AdminRecordMerge.apply(List.of(mount("/shop", clock.next())), true);
        final var key = AdminRecordKey.staticMount(TestGlobals.PROJECT, "site");

        AdminRecordMerge.apply(List.of(tombstone(key, clock.next())), true);

        assertNull(cache.getStaticMount(TestGlobals.PROJECT, "site"));
        assertNull(fs.metadataFiles().readStaticMount(TestGlobals.PROJECT, "site"));
        assertNull(mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")));
    }

    @Test
    public void test_an_invalid_replicated_definition_is_stored_but_never_served() {
        AdminRecordMerge.apply(List.of(mount("/shop", "no-cache\r\nSet-Cookie: x=1", clock.next())), true);

        assertNotNull(cache.getStaticMount(TestGlobals.PROJECT, "site"));
        assertNull(mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")));

        AdminRecordMerge.apply(List.of(mount("/shop/..", clock.next())), true);

        assertNull(mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")));
        AdminRecordMerge.apply(List.of(mount("/shop", clock.next())), true);
        assertNotNull(mountTable.match(TestGlobals.PROJECT, List.of("shop", "a.css")));
    }

    @Test
    public void test_a_mount_record_name_is_validated_like_a_definition() {
        assertNotNull(AdminRecordNames.parse(RECORD_ID));
        assertNull(AdminRecordNames.parse("static_mount|" + TestGlobals.PROJECT + "|../x"));
        assertNull(AdminRecordNames.parse("static_mount|admin|site"));
    }

    @Test
    public void test_saving_and_deleting_name_the_record_they_touch() {
        final var key = AdminRecordKey.staticMount(TestGlobals.PROJECT, "site");

        assertEquals(List.of(key),
                AdminRecordKey.touchedBy(new SaveStaticMountRequest(TestGlobals.PROJECT, "site", "/", "/public")));
        assertEquals(List.of(key), AdminRecordKey.touchedBy(new DeleteStaticMountRequest(TestGlobals.PROJECT, "site")));
        assertEquals(key, AdminRecordKey.parse(RECORD_ID));
    }
}
