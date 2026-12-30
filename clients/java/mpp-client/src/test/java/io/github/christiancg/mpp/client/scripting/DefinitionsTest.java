package io.github.christiancg.mpp.client.scripting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.admin.DataPermission;
import io.github.christiancg.mpp.client.admin.GlobalPermission;
import io.github.christiancg.mpp.client.admin.Permissions;
import io.github.christiancg.mpp.client.admin.ScriptPermission;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class DefinitionsTest {
    @Test
    public void test_a_trigger_needs_an_event_and_exposes_what_was_set() {
        assertThrows(IllegalArgumentException.class, () -> TriggerDefinition.builder("t", "p").build());
        final var trigger = TriggerDefinition.builder("t", "p").events(TriggerEvent.DELETED)
                .timing(TriggerTiming.BEFORE).mode(TriggerMode.BATCH).allowCascade(true).timeout(Duration.ofSeconds(15))
                .enabled(false).ifVersion(4).build();
        assertEquals("t", trigger.name());
        assertEquals("p", trigger.procedureName());
        assertEquals(List.of(TriggerEvent.DELETED), trigger.events());
        assertEquals(TriggerTiming.BEFORE, trigger.timing().orElseThrow());
        assertEquals(TriggerMode.BATCH, trigger.mode().orElseThrow());
        assertTrue(trigger.allowCascade().orElseThrow());
        assertEquals(Duration.ofSeconds(15), trigger.timeout().orElseThrow());
        assertEquals(false, trigger.enabled().orElseThrow());
        assertEquals(OptionalLong.of(4), trigger.ifVersion());
        assertTrue(TriggerDefinition.builder("t", "p").events(TriggerEvent.CREATED).build().ifVersion().isEmpty());
        assertTrue(TriggerDefinition.builder("t", "p").events(TriggerEvent.CREATED).build().timeout().isEmpty());
    }

    @Test
    public void test_a_schedule_takes_exactly_one_of_cron_and_interval() {
        assertThrows(IllegalArgumentException.class, () -> ScheduleDefinition.builder("s", "p").build());
        assertThrows(IllegalArgumentException.class,
                () -> ScheduleDefinition.builder("s", "p").cron("* * * * *").interval(Duration.ofMinutes(1)).build());
        final var schedule = ScheduleDefinition.builder("s", "p").interval(Duration.ofMinutes(1))
                .args(Document.of("a", 1)).timeout(Duration.ofSeconds(5)).description("d").enabled(true).ifVersion(2)
                .build();
        assertEquals("s", schedule.name());
        assertEquals("p", schedule.procedureName());
        assertTrue(schedule.cron().isEmpty());
        assertEquals(Duration.ofMinutes(1), schedule.interval().orElseThrow());
        assertEquals(OptionalLong.of(1), schedule.args().orElseThrow().getLong("a"));
        assertEquals(Duration.ofSeconds(5), schedule.timeout().orElseThrow());
        assertEquals("d", schedule.description().orElseThrow());
        assertTrue(schedule.enabled().orElseThrow());
        assertEquals(OptionalLong.of(2), schedule.ifVersion());
        assertTrue(ScheduleDefinition.builder("s", "p").cron("* * * * *").build().ifVersion().isEmpty());
    }

    @Test
    public void test_an_entrypoint_takes_exactly_one_of_procedure_name_and_procedure() {
        final var inline = ProcedureDefinition.builder("p", "return 1;").build();
        final var neither = assertThrows(IllegalArgumentException.class,
                () -> EntrypointDefinition.builder("e", EntrypointMethod.GET, "/e").build());
        assertEquals("an entrypoint takes exactly one of procedureName and procedure", neither.getMessage());
        assertThrows(IllegalArgumentException.class, () -> EntrypointDefinition.builder("e", EntrypointMethod.GET, "/e")
                .procedureName("p").procedure(inline).build());
    }

    @Test
    public void test_an_inline_procedure_keeps_its_own_if_version() {
        final var versioned = ProcedureDefinition.builder("p", "return 1;").ifVersion(2).build();
        final var entrypoint = EntrypointDefinition.builder("e", EntrypointMethod.POST, "/e").procedure(versioned)
                .build();
        assertEquals(OptionalLong.of(2), entrypoint.procedure().orElseThrow().ifVersion());
        assertTrue(entrypoint.ifVersion().isEmpty());
        final var middleware = MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).procedure(versioned).build();
        assertEquals(OptionalLong.of(2), middleware.procedure().orElseThrow().ifVersion());
        assertTrue(middleware.ifVersion().isEmpty());
    }

    @Test
    public void test_an_entrypoint_definition_exposes_its_fields() {
        final var inline = ProcedureDefinition.builder("p", "return 1;").build();
        final var entrypoint = EntrypointDefinition.builder("e", EntrypointMethod.QUERY, "/search/{term}")
                .procedure(inline).timeout(Duration.ofSeconds(5)).description("d").enabled(false).live(true)
                .ifVersion(3).build();
        assertEquals("e", entrypoint.name());
        assertEquals(EntrypointMethod.QUERY, entrypoint.method());
        assertEquals("/search/{term}", entrypoint.path());
        assertTrue(entrypoint.procedureName().isEmpty());
        assertEquals(inline, entrypoint.procedure().orElseThrow());
        assertEquals(Duration.ofSeconds(5), entrypoint.timeout().orElseThrow());
        assertEquals("d", entrypoint.description().orElseThrow());
        assertEquals(false, entrypoint.enabled().orElseThrow());
        assertEquals(true, entrypoint.live().orElseThrow());
        assertEquals(OptionalLong.of(3), entrypoint.ifVersion());
        final var byName = EntrypointDefinition.builder("e", EntrypointMethod.GET, "/e").procedureName("p").build();
        assertEquals("p", byName.procedureName().orElseThrow());
        assertTrue(byName.procedure().isEmpty());
        assertTrue(byName.ifVersion().isEmpty());
        assertTrue(byName.live().isEmpty());
    }

    @Test
    public void test_a_middleware_takes_exactly_one_of_procedure_name_and_procedure() {
        final var inline = ProcedureDefinition.builder("p", "return 1;").build();
        final var neither = assertThrows(IllegalArgumentException.class,
                () -> MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).build());
        assertEquals("a middleware takes exactly one of procedureName and procedure", neither.getMessage());
        assertThrows(IllegalArgumentException.class, () -> MiddlewareDefinition.builder("m", MiddlewarePhase.EGRESS)
                .procedureName("p").procedure(inline).build());
    }

    @Test
    public void test_a_middleware_definition_exposes_its_fields() {
        final var inline = ProcedureDefinition.builder("p", "return 1;").build();
        final var match = MiddlewareMatch.builder().pathPrefix("/orders").build();
        final var middleware = MiddlewareDefinition.builder("m", MiddlewarePhase.EGRESS).order(5).match(match)
                .procedure(inline).timeout(Duration.ofSeconds(2)).description("d").enabled(false).ifVersion(3).build();
        assertEquals("m", middleware.name());
        assertEquals(MiddlewarePhase.EGRESS, middleware.phase());
        assertEquals(OptionalInt.of(5), middleware.order());
        assertEquals(match, middleware.match().orElseThrow());
        assertTrue(middleware.procedureName().isEmpty());
        assertEquals(inline, middleware.procedure().orElseThrow());
        assertEquals(Duration.ofSeconds(2), middleware.timeout().orElseThrow());
        assertEquals("d", middleware.description().orElseThrow());
        assertEquals(false, middleware.enabled().orElseThrow());
        assertEquals(OptionalLong.of(3), middleware.ifVersion());
        final var byName = MiddlewareDefinition.builder("m", MiddlewarePhase.INGRESS).procedureName("p").build();
        assertEquals("p", byName.procedureName().orElseThrow());
        assertTrue(byName.order().isEmpty());
        assertTrue(byName.match().isEmpty());
        assertTrue(byName.ifVersion().isEmpty());
    }

    @Test
    public void test_middleware_criteria_start_empty_and_keep_what_was_set() {
        final var empty = MiddlewareCriteria.builder().build();
        assertTrue(empty.methods().isEmpty());
        assertTrue(empty.pathPrefix().isEmpty());
        assertTrue(empty.entrypoints().isEmpty());
        assertTrue(empty.targets().isEmpty());
        final var criteria = MiddlewareCriteria.builder().methods(EntrypointMethod.PUT).entrypoints("a", "b")
                .targets(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED).build();
        assertEquals(List.of(EntrypointMethod.PUT), criteria.methods());
        assertEquals(List.of("a", "b"), criteria.entrypoints());
        assertEquals(List.of(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED), criteria.targets());
        final var match = MiddlewareMatch.builder().exclude(criteria).build();
        assertTrue(match.methods().isEmpty());
        assertTrue(match.pathPrefix().isEmpty());
        assertTrue(match.entrypoints().isEmpty());
        assertTrue(match.targets().isEmpty());
        assertEquals(List.of(criteria), match.exclude());
    }

    @Test
    public void test_a_procedure_exposes_what_was_set() {
        final var procedure = ProcedureDefinition.builder("p", "return 1;").description("d").enabled(false).ifVersion(9)
                .build();
        assertEquals("p", procedure.name());
        assertEquals("return 1;", procedure.source());
        assertEquals("d", procedure.description().orElseThrow());
        assertEquals(false, procedure.enabled().orElseThrow());
        assertEquals(OptionalLong.of(9), procedure.ifVersion());
        assertTrue(ProcedureDefinition.builder("p", "s").build().ifVersion().isEmpty());
    }

    @Test
    public void test_permissions_are_immutable_snapshots() {
        final var permissions = Permissions.builder().admin(true).global(GlobalPermission.DROP_PROJECT)
                .project("shop", DataPermission.READ).collection("shop", "orders", DataPermission.READ_WRITE)
                .script("shop", ScriptPermission.NONE).build();
        assertTrue(permissions.admin());
        assertEquals(Set.of(GlobalPermission.DROP_PROJECT), permissions.globalPermissions());
        assertEquals(Map.of("shop", DataPermission.READ), permissions.projectPermissions());
        assertEquals(Map.of("shop|orders", DataPermission.READ_WRITE), permissions.collectionPermissions());
        assertEquals(Map.of("shop", ScriptPermission.NONE), permissions.scriptPermissions());
        assertUnmodifiable(permissions.projectPermissions());
    }

    private static void assertUnmodifiable(Map<?, ?> map) {
        assertThrows(UnsupportedOperationException.class, map::clear);
    }
}
