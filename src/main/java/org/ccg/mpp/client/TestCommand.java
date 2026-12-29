package org.ccg.mpp.client;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.io.LocalTrees;

public final class TestCommand {
    public static final String TEST_SUFFIX = ".test.js";
    public static final String GITHUB_ACTIONS = "GITHUB_ACTIONS";
    private static final String SEPARATOR = "/";
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final Connection connection;
    private final ClientOptions.TestOptions options;
    private final TestOutput output;
    private final PrintStream err;

    public record FileResult(String path, TestReport report, String error, List<String> logs, long durationMs) {
        public boolean failed() {
            return error != null || report != null && report.tests().stream().anyMatch(TestReport.Entry::failed);
        }
    }

    public TestCommand(Connection connection, ClientOptions.TestOptions options, Map<String, String> env,
            PrintStream out, PrintStream err) {
        this.connection = connection;
        this.options = options;
        this.output = new TestOutput(out, "true".equals(env.get(GITHUB_ACTIONS)));
        this.err = err;
    }

    public int run() {
        final var files = collect();
        if (files.isEmpty()) {
            err.println("no " + TEST_SUFFIX + " file found under " + String.join(", ", options.paths()));
            return ClientException.FAILED;
        }
        final var started = System.nanoTime();
        final var results = new ArrayList<FileResult>();
        for (final var file : files.entrySet()) {
            final var result = runFile(file.getKey(), file.getValue());
            output.file(result);
            results.add(result);
        }
        output.summary(results, (System.nanoTime() - started) / NANOS_PER_MILLI);
        if (options.junit() != null) {
            JUnitXml.write(Path.of(options.junit()), results);
        }
        return results.stream().anyMatch(FileResult::failed) ? ClientException.FAILED : ClientException.OK;
    }

    private Map<String, Path> collect() {
        final var files = new TreeMap<String, Path>();
        for (final var given : options.paths()) {
            final var path = pathOf(given);
            if (LocalTrees.isFolder(path)) {
                for (final var relative : walk(path)) {
                    if (relative.endsWith(TEST_SUFFIX)) {
                        files.put(joined(given, relative), LocalTrees.resolve(path, relative));
                    }
                }
            } else if (LocalTrees.exists(path)) {
                files.put(given, path);
            } else {
                throw new ClientException("--test cannot find '" + given + "'", ClientException.FAILED);
            }
        }
        return files;
    }

    private static Path pathOf(String given) {
        try {
            return Path.of(given);
        } catch (InvalidPathException e) {
            throw new ClientException("--test cannot find '" + given + "'", ClientException.FAILED, e);
        }
    }

    private static List<String> walk(Path folder) {
        try {
            return LocalTrees.walk(folder).files();
        } catch (IOException | RuntimeException e) {
            throw new ClientException("cannot read the directory '" + folder + "': " + e.getMessage(),
                    ClientException.FAILED, e);
        }
    }

    private static String joined(String folder, String relative) {
        return (folder.endsWith(SEPARATOR) ? folder : folder + SEPARATOR) + relative;
    }

    private FileResult runFile(String display, Path file) {
        final String source;
        try (var content = LocalTrees.open(file)) {
            source = new String(content.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new FileResult(display, null, "cannot read the file: " + e.getMessage(), List.of(), 0);
        }
        final var started = System.nanoTime();
        final JsonObject reply;
        try {
            reply = connection.send(requestFor(source));
        } catch (ClientException e) {
            if (e.exitCode() != ClientException.FAILED) {
                throw e;
            }
            return new FileResult(display, null, e.getMessage(), List.of(), elapsedSince(started));
        }
        final var durationMs = elapsedSince(started);
        try {
            return resultOf(display, reply, durationMs);
        } catch (ClientException e) {
            return new FileResult(display, null, e.getMessage(), List.of(), durationMs);
        }
    }

    private static FileResult resultOf(String display, JsonObject reply, long durationMs) {
        final var logs = DumpScope.stringsOf(reply, "logs");
        if (!Connection.isOk(reply)) {
            final var code = Connection.errorCodeOf(reply);
            final var message = Connection.stringOf(reply, Connection.MESSAGE);
            return new FileResult(display, null, (code == null ? "" : code + " ") + (message == null ? "" : message),
                    logs, durationMs);
        }
        final var report = TestReport.of(reply.get("result"));
        return new FileResult(display, report == null ? new TestReport(List.of(), logs.size()) : report, null, logs,
                durationMs);
    }

    private static long elapsedSince(long started) {
        return (System.nanoTime() - started) / NANOS_PER_MILLI;
    }

    private JsonObject requestFor(String source) {
        final var request = Requests.onProject("RUN_SCRIPT", options.project());
        request.add(PushDefinitions.SCRIPT, new JsonString(source));
        if (!options.namePatterns().isEmpty()) {
            final var patterns = new JsonArray();
            for (final var pattern : options.namePatterns()) {
                patterns.add(new JsonString(pattern));
            }
            final var args = new JsonObject();
            args.add("testNamePatterns", patterns);
            request.add("args", args);
        }
        return request;
    }
}
