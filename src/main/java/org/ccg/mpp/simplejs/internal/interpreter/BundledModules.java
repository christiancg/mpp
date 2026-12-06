package org.ccg.mpp.simplejs.internal.interpreter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;
import org.ccg.mpp.simplejs.nodes.Program;

final class BundledModules {
    private static final String FOLDER = "/simplejs/node/";
    private static final Map<String, List<String>> SOURCES = Map.of("events", List.of("events"), "util",
            List.of("inspect", "util"), "url", List.of("url"), "querystring", List.of("querystring"), "crypto",
            List.of("cryptokeys", "crypto"));
    private static final Map<String, String> NAMES = names();
    private static final Map<String, Program> PROGRAMS = new ConcurrentHashMap<>();

    private BundledModules() {
    }

    static String nameOf(String specifier) {
        return NAMES.get(specifier);
    }

    static Program program(String name, boolean strictScriptGoal) {
        return PROGRAMS.computeIfAbsent(name + (strictScriptGoal ? ":strict" : ":sloppy"),
                _ -> Parser.parse(Lexer.lexWithPositions(source(name)), strictScriptGoal));
    }

    private static String source(String name) {
        final var text = new StringBuilder();
        for (final var file : SOURCES.get(name)) {
            try (var resource = BundledModules.class.getResourceAsStream(FOLDER + file + ".js")) {
                if (resource == null) {
                    throw new IllegalStateException("missing bundled module " + file);
                }
                text.append(new String(resource.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            } catch (IOException unreadable) {
                throw new IllegalStateException("unreadable bundled module " + file, unreadable);
            }
        }
        return text.toString();
    }

    private static Map<String, String> names() {
        final var names = new HashMap<String, String>();
        for (final var name : SOURCES.keySet()) {
            names.put(name, name);
            names.put("node:" + name, name);
        }
        return Map.copyOf(names);
    }
}
