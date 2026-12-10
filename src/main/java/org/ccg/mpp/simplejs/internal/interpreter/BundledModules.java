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
    private static final String FOLDER = "/simplejs/";
    static final String STREAMS = "streams";
    private static final Map<String, List<String>> NODE_SOURCES = Map.of("events", List.of("node/events"), "util",
            List.of("node/inspect-layout", "node/inspect", "node/compare", "node/util"), "url", List.of("node/url"),
            "querystring", List.of("node/querystring"), "crypto", List.of("node/cryptokeys", "node/crypto"), "stream",
            List.of("node/stream-common", "node/stream-lifecycle", "node/stream-readable", "node/stream-readable-class",
                    "node/stream-writable", "node/stream-duplex", "node/stream-utils", "node/stream-adapters",
                    "node/stream"),
            "assert", List.of("node/compare", "node/assert-diff", "node/assert"), "test",
            List.of("node/test-mock", "node/test-runner", "node/test"));
    private static final Map<String, List<String>> SOURCES = sources();
    private static final Map<String, String> NAMES = names();
    private static final Map<String, Program> PROGRAMS = new ConcurrentHashMap<>();

    private BundledModules() {
    }

    static String nameOf(String specifier) {
        return NAMES.get(specifier);
    }

    static Program program(String name) {
        return PROGRAMS.computeIfAbsent(name, _ -> Parser.parse(Lexer.lexWithPositions(source(name)), false));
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

    private static Map<String, List<String>> sources() {
        final var sources = new HashMap<>(NODE_SOURCES);
        sources.put(STREAMS, List.of("web/streams-common", "web/streams-readable", "web/streams-readable-classes",
                "web/streams-bytes", "web/streams-byob", "web/streams-tee", "web/streams-pipe", "web/streams-writable",
                "web/streams-writable-classes", "web/streams-transform", "web/streams-codecs", "web/streams"));
        return Map.copyOf(sources);
    }

    private static Map<String, String> names() {
        final var names = new HashMap<String, String>();
        for (final var name : NODE_SOURCES.keySet()) {
            names.put(name, name);
            names.put("node:" + name, name);
        }
        return Map.copyOf(names);
    }
}
