package io.github.christiancg.mpp.client.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.Project;
import io.github.christiancg.mpp.client.admin.DataPermission;
import io.github.christiancg.mpp.client.admin.Permissions;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.error.ForbiddenException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.resources.ResourceDefinition;
import io.github.christiancg.mpp.client.resources.ResourceInfo;
import io.github.christiancg.mpp.client.resources.ServiceOptions;
import io.github.christiancg.mpp.testsupport.ServerProcess;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class ResourcesIT extends ServerIT {
    private static final String PROJECT = "resources_it";
    private static final String DAVE_PASSWORD = "Dave-Secret-1234";
    private static final String ADDER = "export async function add(a, b) { return a + b; }";
    private Project project;

    @BeforeAll
    public void createProject() {
        project = client.project(PROJECT);
        project.create();
        client.admin().users().create("dave", DAVE_PASSWORD,
                Permissions.builder().project(PROJECT, DataPermission.READ).build());
    }

    @Test
    public void test_configs_and_secrets_are_saved_listed_read_by_scripts_and_deleted() {
        assertEquals(1,
                project.resources().save(
                        ResourceDefinition.config("flags", Document.of("beta", true)).description("flags").build())
                        .version());
        assertEquals(1, project.resources().save(ResourceDefinition.secret("apiKey", "sk_test_1").build()).version());
        final var listed = project.resources().list();
        assertEquals(List.of("apiKey", "flags"), listed.stream().map(ResourceInfo::name).sorted().toList());
        final var secret = only(project.resources().list(List.of("apiKey"), true));
        assertEquals("SECRET", secret.kind());
        assertTrue(secret.hasValue());
        assertTrue(secret.value().isEmpty());
        assertEquals(ServerProcess.ADMIN, secret.updatedBy().orElseThrow());
        final var flags = only(project.resources().list(List.of("flags"), false));
        assertEquals("CONFIG", flags.kind());
        assertEquals("flags", flags.description().orElseThrow());
        assertTrue(flags.value().isEmpty());
        assertEquals(Map.of("beta", true),
                only(project.resources().list(List.of("flags"), true)).value().orElseThrow());

        final var read = """
                import resources from "resources";
                return { beta: resources.get("flags").beta, key: resources.get("apiKey") };""";
        assertEquals(Map.of("beta", true, "key", "sk_test_1"), project.runScript(read).value());
        assertEquals(2,
                project.resources().save(ResourceDefinition.secret("apiKey").description("rotated").build()).version());
        assertEquals(Map.of("beta", true, "key", "sk_test_1"), project.runScript(read).value());

        final var kindChange = assertThrows(MppException.class,
                () -> project.resources().save(ResourceDefinition.secret("flags", "x").build()));
        assertTrue(kindChange.hasCode(ErrorCode.INVALID_RESOURCE));
        final var stale = assertThrows(ConflictException.class,
                () -> project.resources().save(ResourceDefinition.config("flags", 1).ifVersion(7).build()));
        assertTrue(stale.hasCode(ErrorCode.DEFINITION_VERSION_CONFLICT));

        project.resources().delete("flags");
        project.resources().delete("apiKey");
        assertTrue(project.resources().list().isEmpty());
        final var missing = assertThrows(NotFoundException.class, () -> project.resources().delete("flags"));
        assertTrue(missing.hasCode(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    public void test_a_service_is_saved_called_described_and_refused_to_readers() {
        final var saved = project.resources()
                .save(ResourceDefinition.service("adder", ADDER).description("sums").options(
                        ServiceOptions.builder().idleTimeoutMs(60_000).callTimeoutMs(2_000).maxPendingCalls(4).build())
                        .build());
        assertEquals(1, saved.version());
        final var described = only(project.resources().list(List.of("adder"), false));
        assertEquals("SERVICE", described.kind());
        assertEquals(List.of("add"), described.exports());
        assertEquals(ServerProcess.ADMIN, described.definer().orElseThrow());
        assertTrue(described.source().isEmpty());
        final var options = described.options().orElseThrow();
        assertEquals(60_000, options.idleTimeoutMs().orElseThrow());
        assertEquals(2_000, options.callTimeoutMs().orElseThrow());
        assertEquals(4, options.maxPendingCalls().orElseThrow());

        assertEquals(5, ((Number) project.runScript("""
                import resources from "resources";
                return await resources.get("adder").add(2, 3);""").value()).intValue());
        final var running = only(project.resources().list(List.of("adder"), true));
        assertEquals(ADDER, running.source().orElseThrow());
        assertEquals("RUNNING", running.instance().orElseThrow().state());
        assertTrue(running.instance().orElseThrow().startedAt().isPresent());

        try (var dave = MppClient.connect(ItSettings.of(server).credentials("dave", DAVE_PASSWORD).build())) {
            final var readable = dave.project(PROJECT).resources();
            assertEquals(List.of("adder"), readable.list().stream().map(ResourceInfo::name).toList());
            final var values = assertThrows(ForbiddenException.class, () -> readable.list(true));
            assertTrue(values.hasCode(ErrorCode.SOURCE_REQUIRES_MANAGE));
            assertThrows(ForbiddenException.class, () -> readable.delete("adder"));
        }

        project.resources().delete("adder");
        assertFalse(project.resources().list().stream().anyMatch(resource -> resource.name().equals("adder")));
    }

    private static ResourceInfo only(List<ResourceInfo> resources) {
        assertEquals(1, resources.size());
        return resources.get(0);
    }
}
