package org.ccg.mpp.unit.ops.resource;

import static org.ccg.mpp.unit.ops.resource.ResourceFixture.DEFINER;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.OTHER;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.PROJECT;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.ROOT;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.SERVICES;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.json;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.listed;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.save;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.service;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.valued;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ServiceKindTest {
    private static final String SOURCE = "export async function query(sql) { return sql; }";
    private static final Configuration configuration = Configuration.getInstance();
    private final ResourceCache resources = IocContainer.get(ResourceCache.class);

    @BeforeAll
    static void setUp() throws Exception {
        ResourceFixture.setUp();
    }

    @AfterAll
    static void tearDown() throws Exception {
        configuration.override(ConfigKey.SCRIPTS_ENABLED, ConfigKey.SCRIPTS_ENABLED.defaultValue());
        ResourceFixture.tearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        ResourceFixture.reset();
        configuration.override(ConfigKey.SCRIPTS_ENABLED, ConfigKey.SCRIPTS_ENABLED.defaultValue());
    }

    private static void assertRefused(ErrorCode code, OperationResponse response) {
        assertEquals(code.getCode(), response.getErrorCode(), response.getMessage());
    }

    private static OperationResponse saveWithOptions(String optionsJson) {
        final var request = service("pgPool", SOURCE);
        request.setOptions(json(optionsJson).asJsonObject());
        return save(request, DEFINER);
    }

    @Test
    public void test_a_source_that_does_not_parse_is_refused_with_its_position() {
        final var refused = save(service("pgPool", "export function query( {"), DEFINER);

        assertRefused(ErrorCode.INVALID_PROCEDURE, refused);
        assertTrue(refused.getMessage().matches(".*\\d+.*"), refused.getMessage());
    }

    @Test
    public void test_an_import_that_does_not_resolve_is_refused() {
        final var refused = save(service("pgPool", "import lib from \"procedures/missing\";\n" + SOURCE), DEFINER);

        assertRefused(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND, refused);
        assertTrue(refused.getMessage().contains("procedures/missing"), refused.getMessage());
    }

    @Test
    public void test_exports_are_collected_without_the_lifecycle_hooks() {
        final var source = """
                import net from "net";
                export async function query(sql) { return sql; }
                export function start() {}
                export async function stop() {}
                export const ping = () => "pong";
                const a = 1, b = 2;
                function helper() { return a + b; }
                export { a, b as renamed };
                export default function main() { return helper(); }
                """;

        assertInstanceOf(SaveResourceResponse.class, save(service("pgPool", source), DEFINER));

        final var exports = resources.get(PROJECT, "pgPool").bodyValue("exports").asJsonArray().asList().stream()
                .map(name -> name.asJsonString().getValue()).toList();
        assertEquals(List.of("query", "ping", "a", "renamed"), exports);
        assertEquals(DEFINER, resources.get(PROJECT, "pgPool").getDefiner());
    }

    @Test
    public void test_valid_options_are_stored_whole() {
        assertInstanceOf(SaveResourceResponse.class,
                saveWithOptions("{\"idleTimeoutMs\":1000,\"callTimeoutMs\":60000,\"maxPendingCalls\":256}"));

        final var options = resources.get(PROJECT, "pgPool").bodyValue("options").asJsonObject();
        assertEquals(60000L, options.get("callTimeoutMs").asJsonNumber().getValue().longValue());
        assertEquals(256L, options.get("maxPendingCalls").asJsonNumber().getValue().longValue());
        assertEquals(1000L, options.get("idleTimeoutMs").asJsonNumber().getValue().longValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"retries\":3}", "{\"callTimeoutMs\":60001}", "{\"maxPendingCalls\":257}",
            "{\"maxPendingCalls\":0}", "{\"idleTimeoutMs\":1.5}", "{\"idleTimeoutMs\":\"1000\"}"})
    public void test_options_out_of_bounds_are_refused(String options) {
        assertRefused(ErrorCode.INVALID_RESOURCE, saveWithOptions(options));
    }

    @Test
    public void test_a_service_takes_a_source_and_no_value() {
        assertRefused(ErrorCode.INVALID_RESOURCE, save(service("pgPool", "  "), DEFINER));
        final var withValue = service("pgPool", SOURCE);
        withValue.setValue(json("1"));
        assertRefused(ErrorCode.INVALID_RESOURCE, save(withValue, DEFINER));
        assertRefused(ErrorCode.INVALID_RESOURCE, save(valued("pgPool", "service", null), DEFINER));
    }

    @Test
    public void test_a_service_needs_scripting() {
        configuration.override(ConfigKey.SCRIPTS_ENABLED, "false");

        assertRefused(ErrorCode.SCRIPTS_DISABLED, save(service("pgPool", SOURCE), DEFINER));
    }

    @Test
    public void test_listing_shows_the_definer_exports_options_and_instance_and_the_source_on_request() {
        save(service("pgPool", SOURCE), DEFINER);

        final var summary = listed("pgPool", false);
        assertEquals(DEFINER, summary.get("definer").asJsonString().getValue());
        assertEquals("query", summary.get("exports").asJsonArray().get(0).asJsonString().getValue());
        assertTrue(summary.get("options").isJsonObject());
        assertEquals("running", summary.get("instance").asJsonObject().get("state").asJsonString().getValue());
        assertFalse(summary.has("source"));
        assertEquals(SOURCE, listed("pgPool", true).get("source").asJsonString().getValue());
    }

    @Test
    public void test_a_re_save_and_a_delete_retire_the_running_instance() {
        save(service("pgPool", SOURCE), DEFINER);
        assertTrue(SERVICES.retired().isEmpty(), "a first save has nothing to retire");

        save(service("pgPool", "export function query() { return 2; }"), DEFINER);
        assertEquals(List.of(PROJECT + "|pgPool"), SERVICES.retired());

        ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "pgPool"), DEFINER);
        assertEquals(List.of(PROJECT + "|pgPool", PROJECT + "|pgPool"), SERVICES.retired());
    }

    @Test
    public void test_only_the_definer_an_owner_or_an_admin_replaces_or_deletes_a_service() {
        save(service("pgPool", SOURCE), DEFINER);

        assertRefused(ErrorCode.DEFINITION_OWNED_BY_OTHER_DEFINER, save(service("pgPool", SOURCE), OTHER));
        assertRefused(ErrorCode.DEFINITION_OWNED_BY_OTHER_DEFINER,
                ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "pgPool"), OTHER));
        assertInstanceOf(SaveResourceResponse.class, save(service("pgPool", SOURCE), ROOT));
        assertEquals(ROOT, resources.get(PROJECT, "pgPool").getDefiner());
        assertEquals(OperationStatus.OK,
                ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "pgPool"), ROOT).getStatus());
    }

    @Test
    public void test_disabling_a_service_records_why_and_retires_it() throws Exception {
        save(service("pgPool", SOURCE), DEFINER);
        final var served = resources.get(PROJECT, "pgPool");

        assertTrue(ResourceOperationHelper.disable(PROJECT, served, "its definer lost script RUN"));

        final var stored = resources.get(PROJECT, "pgPool");
        assertFalse(stored.isEnabled());
        assertEquals("its definer lost script RUN", stored.getDisabledReason());
        assertEquals(List.of(PROJECT + "|pgPool"), SERVICES.retired());
        assertFalse(ResourceOperationHelper.disable(PROJECT, served, "again"), "a stale version is left alone");
    }
}
