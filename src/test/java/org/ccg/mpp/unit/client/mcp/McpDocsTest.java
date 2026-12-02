package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.ccg.mpp.client.ClientMode;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.mcp.McpTool;
import org.ccg.mpp.client.mcp.McpToolCatalogue;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.junit.jupiter.api.Test;

public class McpDocsTest {
    private static final Path GUIDE = Path.of("docs/mcp.md");
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");
    private static final Pattern TOOL_NAME = Pattern.compile("[a-z]+(_[a-z]+)*");
    private static final Pattern OPERATION_NAME = Pattern.compile("[A-Z]+(_[A-Z]+)*");
    private static final String MCP_FLAG = "--mcp";

    private record Block(String language, String text) {
    }

    private static String guide() throws IOException {
        return Files.readString(GUIDE, StandardCharsets.UTF_8);
    }

    private static List<Block> blocks(String markdown) {
        final var blocks = new ArrayList<Block>();
        String language = null;
        final var text = new StringBuilder();
        for (final var line : markdown.split("\n", -1)) {
            if (line.strip().startsWith("```")) {
                if (language == null) {
                    language = line.strip().substring(3).strip();
                    text.setLength(0);
                } else {
                    blocks.add(new Block(language, text.toString()));
                    language = null;
                }
            } else if (language != null) {
                text.append(line).append('\n');
            }
        }
        return blocks;
    }

    private static int levelOf(String line) {
        var level = 0;
        while (level < line.length() && line.charAt(level) == '#') {
            level++;
        }
        return level > 0 && level < line.length() && line.charAt(level) == ' ' ? level : 0;
    }

    private static String section(String markdown, String heading) {
        final var lines = markdown.split("\n", -1);
        final var level = levelOf(heading);
        final var text = new StringBuilder();
        var inside = false;
        for (final var line : lines) {
            if (inside) {
                final var lineLevel = levelOf(line);
                if (lineLevel > 0 && lineLevel <= level) {
                    break;
                }
                text.append(line).append('\n');
            } else if (line.equals(heading)) {
                inside = true;
            }
        }
        assertTrue(inside, "the guide has no heading " + heading);
        return text.toString();
    }

    private static List<String> words(String commandLine) {
        final var words = new ArrayList<String>();
        final var current = new StringBuilder();
        char quote = 0;
        for (final var c : commandLine.toCharArray()) {
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    current.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (Character.isWhitespace(c)) {
                if (!current.isEmpty()) {
                    words.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            words.add(current.toString());
        }
        return words;
    }

    private static List<String> unwrappingShells(List<String> words) {
        final var unwrapped = new ArrayList<String>();
        for (final var word : words) {
            if (word.contains(MCP_FLAG) && word.strip().contains(" ")) {
                unwrapped.addAll(words(word));
            } else {
                unwrapped.add(word);
            }
        }
        return unwrapped;
    }

    private static List<String> afterTheJar(List<String> commandWords) {
        final var words = unwrappingShells(commandWords);
        final var jar = words.indexOf("-jar");
        assertTrue(jar >= 0 && jar + 1 < words.size(), "no -jar in " + words);
        return words.subList(jar + 2, words.size());
    }

    private static void assertParsesAsMcp(List<String> clientArgs) {
        final var options = ClientOptions.parse(clientArgs.toArray(String[]::new), Map.of());
        assertEquals(ClientMode.MCP, options.mode(), String.join(" ", clientArgs));
    }

    private static void collectArgs(JsonBaseElement element, List<List<String>> found) {
        if (element.isJsonObject()) {
            final var object = element.asJsonObject();
            final var args = object.get("args");
            if (args != null && args.isJsonArray()) {
                final var list = new ArrayList<String>();
                args.asJsonArray().forEach(arg -> list.add(arg.asJsonString().getValue()));
                if (unwrappingShells(list).contains(MCP_FLAG)) {
                    found.add(list);
                }
            }
            object.entrySet().forEach(entry -> collectArgs(entry.getValue(), found));
        } else if (element.isJsonArray()) {
            element.asJsonArray().forEach(item -> collectArgs(item, found));
        }
    }

    private static Set<String> spans(String text, Pattern accepted) {
        final var found = new TreeSet<String>();
        final var matcher = CODE_SPAN.matcher(text);
        while (matcher.find()) {
            if (accepted.matcher(matcher.group(1)).matches()) {
                found.add(matcher.group(1));
            }
        }
        return found;
    }

    @Test
    public void test_documented_mcp_command_lines_parse() throws IOException {
        var checked = 0;
        for (final var block : blocks(guide())) {
            if (block.language().equals("bash")) {
                for (final var line : block.text().replace("\\\n", " ").split("\n")) {
                    if (line.contains(MCP_FLAG)) {
                        assertParsesAsMcp(afterTheJar(words(line)));
                        checked++;
                    }
                }
            } else if (block.language().equals("json") && block.text().contains(MCP_FLAG)) {
                final var found = new ArrayList<List<String>>();
                collectArgs(eJson.fromJson(block.text(), JsonObject.class), found);
                assertFalse(found.isEmpty(), block.text());
                for (final var args : found) {
                    assertParsesAsMcp(afterTheJar(args));
                    checked++;
                }
            }
        }
        assertTrue(checked >= 6, "only " + checked + " documented command lines found");
    }

    @Test
    public void test_documented_tool_names_exist() throws IOException {
        final var tableLines = section(guide(), "## What you can do").lines().filter(line -> line.startsWith("|"))
                .collect(Collectors.joining("\n"));
        final var documented = spans(tableLines, TOOL_NAME);
        final var catalogued = McpToolCatalogue.load().tools().stream().map(McpTool::name)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(catalogued, documented);
    }

    @Test
    public void test_unexposed_operations_match_the_catalogue() throws IOException {
        final var listed = spans(section(guide(), "### Operations without a tool"), OPERATION_NAME);
        assertEquals(new TreeSet<>(McpToolCatalogue.UNEXPOSED_OPERATIONS), listed);
    }
}
