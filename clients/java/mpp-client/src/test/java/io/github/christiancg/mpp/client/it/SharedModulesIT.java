package io.github.christiancg.mpp.client.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.admin.DataPermission;
import io.github.christiancg.mpp.client.admin.Permissions;
import io.github.christiancg.mpp.client.error.ForbiddenException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.scripting.ProcedureDefinition;
import io.github.christiancg.mpp.client.shared.SharedModuleDefinition;
import io.github.christiancg.mpp.client.shared.SharedModuleInfo;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class SharedModulesIT extends ServerIT {
    private static final String PROJECT = "shared_it";
    private static final String OTHER = "shared_other";
    private static final String MODULE = "constants";
    private static final String SOURCE = "export const one = 1;";
    private static final String CAROL_PASSWORD = "Carol-Secret-1234";

    @BeforeAll
    public void createProjects() {
        client.project(PROJECT).create();
        client.project(OTHER).create();
        client.admin().users().create("carol", CAROL_PASSWORD,
                Permissions.builder().project(PROJECT, DataPermission.READ).build());
    }

    @Test
    public void test_a_module_is_saved_listed_imported_refused_to_readers_and_deleted() {
        final var saved = client.sharedModules().save(
                SharedModuleDefinition.builder(MODULE, SOURCE).sharedWith(PROJECT).description("numbers").build());
        assertEquals(1, saved.version());
        final var listed = client.sharedModules().list();
        assertEquals(List.of(MODULE), listed.stream().map(SharedModuleInfo::name).toList());
        final var module = listed.get(0);
        assertEquals("numbers", module.description().orElseThrow());
        assertFalse(module.allProjects());
        assertEquals(List.of(PROJECT), module.projects());
        assertEquals(1, module.version());
        assertTrue(module.enabled());
        assertTrue(module.sourceHash().isPresent());
        assertTrue(module.source().isEmpty());
        assertTrue(module.updatedAt().toEpochMilli() > 0);
        assertEquals(SOURCE, client.sharedModules().list(true).get(0).source().orElseThrow());
        assertEquals(List.of(MODULE),
                client.sharedModules().listFor(PROJECT).stream().map(SharedModuleInfo::name).toList());
        assertEquals(SOURCE, client.sharedModules().listFor(PROJECT, true).get(0).source().orElseThrow());
        assertTrue(client.sharedModules().listFor(OTHER).isEmpty());

        final var shop = client.project(PROJECT);
        shop.procedures().save(ProcedureDefinition
                .builder("read_one", "import { one } from \"shared/" + MODULE + "\"; return one;").build());
        assertEquals(1, ((Number) shop.procedures().call("read_one").value()).intValue());

        try (var carol = MppClient.connect(ItSettings.of(server).credentials("carol", CAROL_PASSWORD).build())) {
            assertEquals(List.of(MODULE), carol.sharedModules().list().stream().map(SharedModuleInfo::name).toList());
            final var refused = assertThrows(ForbiddenException.class, () -> carol.sharedModules()
                    .save(SharedModuleDefinition.builder("mine", SOURCE).sharedWith(PROJECT).build()));
            assertTrue(refused.hasCode(ErrorCode.NO_PERMISSIONS));
            final var source = assertThrows(ForbiddenException.class,
                    () -> carol.sharedModules().listFor(PROJECT, true));
            assertTrue(source.hasCode(ErrorCode.SOURCE_REQUIRES_MANAGE));
        }

        shop.procedures().delete("read_one");
        client.sharedModules().delete(MODULE);
        assertTrue(client.sharedModules().list().isEmpty());
    }
}
