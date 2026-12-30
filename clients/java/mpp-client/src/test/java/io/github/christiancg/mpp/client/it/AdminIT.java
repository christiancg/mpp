package io.github.christiancg.mpp.client.it;

import static io.github.christiancg.mpp.client.query.Filters.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.admin.DataPermission;
import io.github.christiancg.mpp.client.admin.Permissions;
import io.github.christiancg.mpp.client.error.AuthenticationException;
import io.github.christiancg.mpp.client.error.ForbiddenException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.quotas.ProjectQuota;
import io.github.christiancg.mpp.client.quotas.ProjectQuotaChanges;
import io.github.christiancg.mpp.client.quotas.QuotaLimit;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class AdminIT extends ServerIT {
    private static final String BOB_PASSWORD = "Bob-Secret-1234";

    private MppClient asBob() {
        return MppClient.connect(ItSettings.of(server).credentials("bob", BOB_PASSWORD).build());
    }

    @Test
    public void test_users_permissions_owners_and_passwords() {
        client.project("admin_it").create();
        client.project("admin_it").collection("orders").create();
        client.admin().users().create("bob", BOB_PASSWORD,
                Permissions.builder().project("admin_it", DataPermission.READ).build());
        try (var bob = asBob()) {
            final var orders = bob.project("admin_it").collection("orders");
            assertTrue(orders.query().toList().isEmpty());
            final var refused = assertThrows(ForbiddenException.class, () -> orders.save(Document.of("_id", "x")));
            assertTrue(refused.rawCode().orElseThrow().startsWith("403"));
            assertThrows(ForbiddenException.class, () -> bob.admin().users().list());
            bob.changePassword(BOB_PASSWORD, "Bob-Secret-5678");
        }
        assertThrows(AuthenticationException.class, () -> asBob().close());
        client.admin().users().changePermissions("bob",
                Permissions.builder().project("admin_it", DataPermission.READ_WRITE).build());
        client.admin().users().setPassword("bob", BOB_PASSWORD);
        try (var bob = asBob()) {
            bob.project("admin_it").collection("orders").save(Document.of("_id", "y"));
        }
        client.project("admin_it").setOwners(List.of("bob"));
        final var listed = client.admin().users().list(field("_id").eq("bob"));
        assertEquals(1, listed.size());
        assertEquals(List.of("admin_it"), listed.get(0).ownedProjects());
        assertTrue(client.admin().users().list().size() >= 2);
        client.admin().users().delete("bob");
        assertTrue(client.admin().users().list(field("_id").eq("bob")).isEmpty());
    }

    @Test
    public void test_server_info_stats_and_transactions() {
        final var info = client.serverInfo();
        assertEquals("READY", info.state().orElseThrow());
        assertTrue(info.version().isPresent());
        assertTrue(info.raw().has("node"));
        client.project("stats_it").create();
        assertFalse(client.projectStats().fieldNames().isEmpty());
        assertNotNull(client.project("stats_it").stats());
        assertTrue(client.admin().transactions().list().isEmpty());
    }

    @Test
    public void test_quotas_are_set_at_creation_changed_reset_and_enforced() {
        final var project = client.project("quota_it");
        project.create(ProjectQuotaChanges.create().set(ProjectQuota.COLLECTIONS, 1).set(ProjectQuota.SERVICES, 4));
        project.collection("first").create();
        final var created = project.quotas();
        assertEquals(15, created.size());
        assertEquals(new QuotaLimit(1, false, true, OptionalLong.of(1)), created.get(ProjectQuota.COLLECTIONS));
        assertEquals(4, created.get(ProjectQuota.SERVICES).limit());
        assertThrows(MppException.class, () -> project.collection("second").create());
        final var changed = project
                .setQuotas(ProjectQuotaChanges.create().set(ProjectQuota.COLLECTIONS, 2).reset(ProjectQuota.SERVICES));
        assertEquals(15, changed.size());
        assertEquals(2, changed.get(ProjectQuota.COLLECTIONS).limit());
        assertTrue(changed.get(ProjectQuota.COLLECTIONS).overridden());
        assertFalse(changed.get(ProjectQuota.SERVICES).overridden());
        project.collection("second").create();
        assertEquals(OptionalLong.of(2), project.quotas().get(ProjectQuota.COLLECTIONS).used());
        final var invalid = assertThrows(MppException.class, () -> client.project("missing_quota_it")
                .setQuotas(ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 1)));
        assertTrue(invalid.rawCode().isPresent());
    }
}
