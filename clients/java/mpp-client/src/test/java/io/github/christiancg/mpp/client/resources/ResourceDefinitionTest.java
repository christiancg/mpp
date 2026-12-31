package io.github.christiancg.mpp.client.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class ResourceDefinitionTest {
    @Test
    public void test_a_config_leaves_every_option_to_the_server() {
        final var config = ResourceDefinition.config("flags", true).build();
        assertEquals("flags", config.name());
        assertEquals(ResourceKind.CONFIG, config.kind());
        assertEquals(true, config.value().orElseThrow());
        assertTrue(config.source().isEmpty());
        assertTrue(config.options().isEmpty());
        assertTrue(config.description().isEmpty());
        assertTrue(config.enabled().isEmpty());
        assertTrue(config.ifVersion().isEmpty());
    }

    @Test
    public void test_a_secret_update_may_leave_its_value_out() {
        final var secret = ResourceDefinition.secret("key").description("rotated").enabled(false).ifVersion(2).build();
        assertEquals(ResourceKind.SECRET, secret.kind());
        assertTrue(secret.value().isEmpty());
        assertEquals("rotated", secret.description().orElseThrow());
        assertEquals(false, secret.enabled().orElseThrow());
        assertEquals(OptionalLong.of(2), secret.ifVersion());
        assertEquals("sk", ResourceDefinition.secret("key", "sk").build().value().orElseThrow());
    }

    @Test
    public void test_a_service_exposes_its_source_and_options() {
        final var options = ServiceOptions.builder().idleTimeoutMs(300_000).callTimeoutMs(5_000).maxPendingCalls(8)
                .build();
        final var service = ResourceDefinition.service("pool", "export const a = 1;").options(options).build();
        assertEquals(ResourceKind.SERVICE, service.kind());
        assertEquals("export const a = 1;", service.source().orElseThrow());
        assertTrue(service.value().isEmpty());
        assertEquals(options, service.options().orElseThrow());
        assertEquals(OptionalLong.of(300_000), options.idleTimeoutMs());
        assertEquals(OptionalLong.of(5_000), options.callTimeoutMs());
        assertEquals(OptionalLong.of(8), options.maxPendingCalls());
        assertEquals(new ServiceOptions(OptionalLong.empty(), OptionalLong.empty(), OptionalLong.empty()),
                ServiceOptions.builder().build());
    }

    @Test
    public void test_service_options_are_refused_on_other_kinds_and_a_name_is_required() {
        final var options = ServiceOptions.builder().callTimeoutMs(1_000).build();
        assertThrows(IllegalArgumentException.class,
                () -> ResourceDefinition.config("flags", 1).options(options).build());
        assertThrows(IllegalArgumentException.class, () -> ResourceDefinition.secret("key").options(options).build());
        assertThrows(NullPointerException.class, () -> ResourceDefinition.secret(null));
        assertEquals("SERVICE", ResourceKind.SERVICE.wireName());
    }
}
