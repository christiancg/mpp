package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.ccg.mpp.client.mcp.DocSections;
import org.ccg.mpp.client.mcp.McpTool;
import org.ccg.mpp.client.mcp.McpToolCatalogue;
import org.ccg.mpp.client.mcp.WireToolCall;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.unit.protocol.ProtocolFiles;
import org.junit.jupiter.api.Test;

public class McpToolCatalogueTest {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Pattern LOWER_SNAKE_CASE = Pattern.compile("[a-z]+(_[a-z]+)*");
    private static final McpToolCatalogue catalogue = McpToolCatalogue.load();

    private static List<McpTool> wireTools() {
        return catalogue.tools().stream().filter(McpTool::isWire).toList();
    }

    private static boolean isDestructive(String operation) {
        return operation.startsWith("DROP_") || operation.startsWith("DELETE") || operation.startsWith("RESOLVE_")
                || "CANCEL_SCRIPT_RUN".equals(operation) || "CLOSE_LIVE_STREAMS".equals(operation)
                || "REINDEX".equals(operation);
    }

    private static boolean isReadOnly(String operation) {
        return "FIND_BY_ID".equals(operation) || "AGGREGATE".equals(operation) || "SERVER_INFO".equals(operation)
                || operation.startsWith("GET_") || operation.startsWith("LIST_") || operation.startsWith("READ_")
                || operation.startsWith("STAT_");
    }

    private static boolean hint(McpTool tool, String name) {
        final var value = tool.annotations().get(name);
        return value != null && value.asJsonBoolean().getValue();
    }

    private static List<JsonObject> fixtureRequests() throws IOException {
        final var requests = new ArrayList<JsonObject>();
        try (Stream<java.nio.file.Path> files = Files.list(ProtocolFiles.REQUEST_FIXTURES)) {
            for (final var file : files.sorted().toList()) {
                final var fixture = eJson.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
                for (final JsonBaseElement element : fixture.get("cases").asJsonArray()) {
                    requests.add(element.asJsonObject().get("request").asJsonObject());
                }
            }
        }
        return requests;
    }

    private static McpTool toolFor(String operation) {
        return wireTools().stream().filter(tool -> tool.operation().equals(operation)).findFirst().orElse(null);
    }

    @Test
    public void test_every_client_facing_operation_has_a_tool_or_is_unexposed() {
        final var expected = new TreeSet<String>();
        for (final var type : ProtocolFiles.clientFacingOperations()) {
            if (!McpToolCatalogue.UNEXPOSED_OPERATIONS.contains(type.name())) {
                expected.add(type.name());
            }
        }
        final var exposed = new TreeSet<String>();
        for (final var tool : wireTools()) {
            assertFalse(McpToolCatalogue.UNEXPOSED_OPERATIONS.contains(tool.operation()), tool.name());
            assertTrue(exposed.add(tool.operation()), "two tools for " + tool.operation());
        }
        assertEquals(expected, exposed);
    }

    @Test
    public void test_every_request_fixture_is_reproduced_by_its_tool() throws IOException {
        var checked = 0;
        for (final var request : fixtureRequests()) {
            final var operation = request.get("type").asJsonString().getValue();
            final var tool = toolFor(operation);
            if (tool == null) {
                assertTrue(McpToolCatalogue.UNEXPOSED_OPERATIONS.contains(operation), operation);
                continue;
            }
            final var arguments = request.copyWithout("type");
            final var validation = eJson.validateInstance(arguments, tool.inputSchema());
            assertTrue(validation.isValid(), operation + " " + eJson.toJson(arguments) + " " + validation.getErrors());
            assertEquals(request, WireToolCall.requestFor(tool, arguments), operation);
            checked++;
        }
        assertTrue(checked > wireTools().size(), "only " + checked + " fixtures checked");
    }

    @Test
    public void test_admin_only_matches_the_server() {
        for (final var tool : wireTools()) {
            assertEquals(AuthorizationChecker.isAdminOnly(OperationType.valueOf(tool.operation())), tool.adminOnly(),
                    tool.name());
        }
    }

    @Test
    public void test_every_reference_resolves() {
        final var docs = DocSections.load();
        for (final var tool : wireTools()) {
            assertNotNull(tool.reference(), tool.name());
            assertTrue(docs.read(tool.reference()).isPresent(), tool.name() + " -> " + tool.reference());
        }
    }

    @Test
    public void test_destructive_and_read_only_hints() {
        for (final var tool : wireTools()) {
            assertEquals(isDestructive(tool.operation()), hint(tool, "destructiveHint"), tool.name());
            assertEquals(isReadOnly(tool.operation()), hint(tool, "readOnlyHint"), tool.name());
        }
    }

    @Test
    public void test_input_schemas_are_valid_schemas() {
        for (final var tool : catalogue.tools()) {
            final var schema = tool.inputSchema();
            assertEquals("object", schema.get("type").asJsonString().getValue(), tool.name());
            final var validation = eJson.validateSchema(schema);
            assertTrue(validation.isValid(), tool.name() + " " + validation.getErrors());
        }
    }

    @Test
    public void test_names_are_unique_and_lower_snake_case() {
        final Set<String> names = new HashSet<>();
        for (final var tool : catalogue.tools()) {
            assertTrue(LOWER_SNAKE_CASE.matcher(tool.name()).matches(), tool.name());
            assertTrue(names.add(tool.name()), tool.name());
            assertFalse(tool.title().isBlank(), tool.name());
            assertFalse(tool.description().isBlank(), tool.name());
            if (tool.isWire()) {
                assertEquals(tool.operation().toLowerCase(java.util.Locale.ROOT), tool.name());
            }
        }
        assertEquals(76, names.size());
    }

    @Test
    public void test_tools_that_publish_over_http_say_it_is_public() {
        for (final var name : List.of("save_entrypoint", "save_static_mount")) {
            final var description = catalogue.byName(name).orElseThrow().description();
            assertTrue(description.contains(" are public: ") && description.contains("anyone who can reach"),
                    name + ": " + description);
        }
        assertTrue(catalogue.byName("save_middleware").orElseThrow().description().contains("authentication"));
    }

    @Test
    public void test_hidden_tools_are_exactly_the_admin_only_ones() {
        final var hidden = new HashSet<>(catalogue.tools());
        catalogue.visibleTo(false).forEach(hidden::remove);
        assertFalse(hidden.isEmpty());
        assertTrue(hidden.stream().allMatch(McpTool::adminOnly));
        assertEquals(catalogue.tools(), catalogue.visibleTo(true));
    }
}
