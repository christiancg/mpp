package org.ccg.mpp.client.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

public final class McpToolCatalogue {
    public static final Set<String> UNEXPOSED_OPERATIONS = Set.of("AUTHENTICATE", "CLOSE_CONNECTION", "LISTEN",
            "STOP_LISTEN", "DEBUG_ATTACH", "DEBUG_CONFIGURE", "DEBUG_SET_BREAKPOINTS", "DEBUG_CONTROL",
            "DEBUG_STACK_TRACE", "DEBUG_SCOPES", "DEBUG_VARIABLES", "DEBUG_EVALUATE", "DEBUG_SOURCE", "DEBUG_DETACH");
    public static final List<String> AREAS = List.of("data", "ddl", "indexes", "schema", "transactions", "scripting",
            "resources", "http", "files", "users", "info", "local");
    private static final String FOLDER = "/mcp/tools/";
    private static final EJson eJson = IocContainer.get(EJson.class);

    private final Map<String, McpTool> byName;

    private McpToolCatalogue(Map<String, McpTool> byName) {
        this.byName = byName;
    }

    public static McpToolCatalogue load() {
        final var byName = new LinkedHashMap<String, McpTool>();
        for (final var area : AREAS) {
            final var file = eJson.fromJson(BundledResources.read(FOLDER + area + ".json"), JsonObject.class);
            for (final var element : file.get("tools").asJsonArray()) {
                final var tool = toolOf(element.asJsonObject());
                if (byName.putIfAbsent(tool.name(), tool) != null) {
                    throw new IllegalStateException("the MCP tool " + tool.name() + " is defined twice");
                }
            }
        }
        return new McpToolCatalogue(byName);
    }

    public List<McpTool> tools() {
        return List.copyOf(byName.values());
    }

    public List<McpTool> visibleTo(boolean admin) {
        final var visible = new ArrayList<McpTool>();
        for (final var tool : byName.values()) {
            if (admin || !tool.adminOnly()) {
                visible.add(tool);
            }
        }
        return visible;
    }

    public Optional<McpTool> byName(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    private static McpTool toolOf(JsonObject entry) {
        final var adminOnly = entry.get("adminOnly");
        return new McpTool(stringOf(entry, "name"), stringOf(entry, "operation"), stringOf(entry, "title"),
                stringOf(entry, "description"), stringOf(entry, "reference"),
                adminOnly != null && adminOnly.asJsonBoolean().getValue(), entry.get("annotations").asJsonObject(),
                entry.get("inputSchema").asJsonObject());
    }

    private static String stringOf(JsonObject entry, String field) {
        final var value = entry.get(field);
        return value == null ? null : value.asJsonString().getValue();
    }
}
