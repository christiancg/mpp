package org.ccg.mpp.cluster.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resource.ServiceLifecycle;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ResourceRecordsTest extends AdminRecordTestBase {
    private static final String NAME = "pgPool";
    private final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private final ServiceLifecycleHolder serviceHooks = IocContainer.get(ServiceLifecycleHolder.class);
    private final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final List<String> retired = new ArrayList<>();
    private SealingKey previousKey;

    @BeforeEach
    void installHooks() {
        previousKey = resourceKey.current();
        resourceKey.install(SealingKey.generate());
        serviceHooks.install(new ServiceLifecycle() {
            @Override
            public void retire(String projectName, String name) {
                retired.add(projectName + "|" + name);
            }

            @Override
            public void retireProject(String projectName) {
                retired.add(projectName);
            }

            @Override
            public JsonObject instanceOf(String projectName, String name) {
                return new JsonObject();
            }
        });
    }

    @AfterEach
    void resetHooks() {
        serviceHooks.reset();
        resourceKey.install(previousKey);
    }

    private static AdminRecord service(String projectName, String source, long version) {
        final var body = new JsonObject();
        body.add("source", new JsonString(source));
        body.add("definer", new JsonString("alice"));
        final var json = new ResourceDefinition(NAME, ResourceDefinition.SERVICE, true, null, body, 1L, 0L, 0L, "alice")
                .toJsonObject();
        json.addProperty("writeVersion", Long.toString(version));
        return new AdminRecord(AdminRecordKey.resource(projectName, NAME), version, json);
    }

    @Test
    public void test_a_replicated_resource_is_stored_cached_and_retires_the_local_instance() throws Exception {
        final var first = AdminRecordMerge
                .apply(List.of(service(TestGlobals.PROJECT, "export const a = 1;", clock.next())), true);

        assertTrue(first.complete());
        assertNotNull(fs.metadataFiles().readResource(TestGlobals.PROJECT, NAME));
        assertEquals("export const a = 1;", resources.get(TestGlobals.PROJECT, NAME).bodyString("source"));
        final var key = AdminRecordKey.resource(TestGlobals.PROJECT, NAME);
        assertTrue(AdminRecords.all().stream().anyMatch(record -> record.key().equals(key)));
        assertEquals(List.of(TestGlobals.PROJECT + "|" + NAME), retired);

        AdminRecordMerge.apply(List.of(service(TestGlobals.PROJECT, "export const a = 2;", clock.next())), true);

        assertEquals("export const a = 2;", resources.get(TestGlobals.PROJECT, NAME).bodyString("source"));
        assertEquals(2, retired.size());
    }

    @Test
    public void test_a_replicated_tombstone_removes_the_resource() throws Exception {
        AdminRecordMerge.apply(List.of(service(TestGlobals.PROJECT, "export const a = 1;", clock.next())), true);

        AdminRecordMerge.apply(List.of(tombstone(AdminRecordKey.resource(TestGlobals.PROJECT, NAME), clock.next())),
                true);

        assertNull(resources.get(TestGlobals.PROJECT, NAME));
        assertNull(fs.metadataFiles().readResource(TestGlobals.PROJECT, NAME));
        assertEquals(2, retired.size());
    }

    @Test
    public void test_a_resource_is_fenced_by_its_project() throws Exception {
        final var orphan = AdminRecordMerge.apply(List.of(service("ghostProject", "export const a = 1;", clock.next())),
                true);
        assertFalse(orphan.complete(), "a project this node has never seen leaves the round incomplete");

        final var stale = service("ghostProject", "export const a = 1;", clock.next());
        AdminStamp.tombstoneAt(AdminRecordKey.project("ghostProject"), clock.next());

        assertTrue(AdminRecordMerge.apply(List.of(stale), true).complete(),
                "a resource of a dropped generation is skipped as applied");
        assertNull(resources.get("ghostProject", NAME));
        assertTrue(retired.isEmpty());
    }

    @Test
    public void test_only_the_sealed_secret_travels_in_the_admin_record() throws Exception {
        final var save = new SaveResourceRequest(TestGlobals.PROJECT, "stripeKey", ResourceDefinition.SECRET);
        save.setValue(new JsonString("sk_live_0123456789"));
        ResourceOperationHelper.process(save, "alice");

        final var records = AdminRecords.of(AdminRecordKey.touchedBy(save));

        assertEquals(1, records.size());
        final var wire = eJson.toJson(records.getFirst().body());
        assertFalse(wire.contains("sk_live"), wire);
        final var keyId = resourceKey.keyId();
        assertNotNull(keyId);
        assertTrue(wire.contains(keyId), wire);
    }

    @Test
    public void test_a_coordinated_delete_leaves_a_tombstone_for_the_peers() throws Exception {
        final var save = new SaveResourceRequest(TestGlobals.PROJECT, "flags", ResourceDefinition.CONFIG);
        save.setValue(new JsonString("on"));
        ResourceOperationHelper.process(save, "alice");

        ResourceOperationHelper.process(new DeleteResourceRequest(TestGlobals.PROJECT, "flags"), "alice");

        final var key = AdminRecordKey.resource(TestGlobals.PROJECT, "flags");
        assertTrue(tombstones().containsKey(key.id()));
        assertTrue(AdminRecords.of(List.of(key)).getFirst().isTombstone());
    }

    @Test
    public void test_a_resource_record_name_is_validated_like_a_definition() {
        final var key = AdminRecordKey.resource(TestGlobals.PROJECT, NAME);

        assertEquals(key, AdminRecordNames.parse("resource|" + TestGlobals.PROJECT + "|" + NAME));
        assertNull(AdminRecordNames.parse("resource|" + TestGlobals.PROJECT + "|../x"));
        assertNull(AdminRecordNames.parse("resource|admin|" + NAME));
        assertEquals(List.of(key),
                AdminRecordKey.touchedBy(new SaveResourceRequest(TestGlobals.PROJECT, NAME, "SERVICE")));
        assertEquals(List.of(key), AdminRecordKey.touchedBy(new DeleteResourceRequest(TestGlobals.PROJECT, NAME)));
        assertEquals(AdminRecordKey.Kind.values().length - 1, AdminRecordKey.Kind.RESOURCE.ordinal(),
                "a definition kind sorts after its parents");
    }
}
