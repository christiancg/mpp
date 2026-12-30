package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.DumpScope;
import org.ccg.mpp.client.TestCommand;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class TestCommandTest {
    private static final String PASSED = "{\"name\":\"applies the discount\",\"path\":[\"pricing\",\"applies the"
            + " discount\"],\"status\":\"passed\",\"line\":4,\"durationMs\":3,\"logRange\":[0,1]}";
    private static final String FAILED = "{\"name\":\"rounds\",\"path\":[\"pricing\",\"rounds\"],\"status\":\"failed\","
            + "\"line\":14,\"durationMs\":2.6,\"logRange\":[1,4],\"error\":{\"name\":\"AssertionError\",\"code\":"
            + "\"ERR_ASSERTION\",\"operator\":\"strictEqual\",\"message\":\"Expected values to be strictly"
            + " equal:\\n\\n90 !== 95\\n\",\"actual\":\"90\",\"expected\":\"95\",\"stack\":\"AssertionError"
            + " [ERR_ASSERTION]: Expected\\n    at <anonymous> (main:15:12)\"}}";
    private static final String SKIPPED = "{\"name\":\"later\",\"path\":[\"later\"],\"status\":\"skipped\","
            + "\"line\":20,\"durationMs\":0,\"logRange\":[4,4],\"reason\":\"not yet\"}";
    private static final String TODO = "{\"name\":\"someday\",\"path\":[\"someday\"],\"status\":\"todo\",\"line\":21,"
            + "\"durationMs\":0,\"logRange\":[4,4]}";
    private static final String CANCELLED = "{\"name\":\"after hook\",\"path\":[\"db\",\"after hook\"],\"status\":"
            + "\"cancelled\",\"line\":30,\"durationMs\":0,\"logRange\":[4,4],\"error\":{\"name\":\"Error\",\"message\":"
            + "\"before hook failed\"}}";

    @TempDir
    Path work;
    private FakeLineServer server;
    private final Map<String, String> replies = new HashMap<>();
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        server.respond("RUN_SCRIPT", request -> replies.getOrDefault(Connection.stringOf(request, "script"),
                FakeLineServer.ok("RUN_SCRIPT", "\"result\":null,\"logs\":[]")));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private static String report(int emitted, String... tests) {
        return "{\"tests\":[" + String.join(",", tests) + "],\"summary\":{\"passed\":0},\"logLinesEmitted\":" + emitted
                + "}";
    }

    private void file(String relative, String source, String result, String... logs) throws IOException {
        final var path = work.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(path.getParent()));
        Files.writeString(path, source, StandardCharsets.UTF_8);
        final var lines = logs.length == 0 ? "" : "\"" + String.join("\",\"", logs) + "\"";
        replies.put(source, FakeLineServer.ok("RUN_SCRIPT", "\"result\":" + result + ",\"logs\":[" + lines + "]"));
    }

    private int test(Map<String, String> env, List<String> patterns, String junit, String... paths) throws IOException {
        final var given = paths.length == 0
                ? List.of(work.resolve("tests").toString())
                : Stream.of(paths).map(path -> work.resolve(path).toString()).toList();
        try (var connection = server.connect()) {
            return new TestCommand(connection, new ClientOptions.TestOptions(given, "shop", patterns, junit), env,
                    new PrintStream(stdout, true, StandardCharsets.UTF_8),
                    new PrintStream(stderr, true, StandardCharsets.UTF_8)).run();
        }
    }

    private int test(String... paths) throws IOException {
        return test(Map.of(), List.of(), null, paths);
    }

    private String out() {
        return stdout.toString(StandardCharsets.UTF_8).replace(work.toString() + "/", "");
    }

    private List<String> scriptsSent() {
        return server.requests().stream().filter(r -> "RUN_SCRIPT".equals(Connection.stringOf(r, "type")))
                .map(r -> Connection.stringOf(r, "script")).toList();
    }

    @Test
    public void test_files_are_collected_recursively_sorted_and_a_given_file_is_taken_as_is() throws IOException {
        file("tests/b.test.js", "b", report(0));
        file("tests/a.test.js", "a", report(0));
        file("tests/sub/c.test.js", "c", report(0));
        file("tests/helper.js", "helper", report(0));
        file("other/x.js", "x", report(0));

        assertEquals(ClientException.OK, test("tests", "other/x.js"));

        assertEquals(List.of("x", "a", "b", "c"), scriptsSent());
        assertEquals("shop", Connection.stringOf(server.requests().getFirst(), "project"));
        assertFalse(server.requests().getFirst().has("args"));
    }

    @Test
    public void test_every_status_is_printed_with_the_failure_message_and_its_logs() throws IOException {
        file("tests/pricing.test.js", "pricing", report(4, PASSED, FAILED, SKIPPED, TODO, CANCELLED), "one", "two",
                "three", "four");

        assertEquals(ClientException.FAILED, test());

        final var out = out();
        assertTrue(out.contains("tests/pricing.test.js\n  PASS pricing > applies the discount (3 ms)\n"), out);
        assertTrue(out.contains("""
                  FAIL pricing > rounds (3 ms)
                    AssertionError: Expected values to be strictly equal:
                    90 !== 95
                    at <anonymous> (main:15:12)
                    | two
                    | three
                    | four
                """), out);
        assertFalse(out.contains("| one"), out);
        assertTrue(out.contains("  SKIP later (not yet)\n  TODO someday\n"), out);
        assertTrue(out.contains("  CANCELLED db > after hook (0 ms)\n    Error: before hook failed\n"), out);
        assertTrue(out.matches("(?s).*tests 5, passed 1, failed 1, skipped 1, todo 1, cancelled 1, files 1, \\d+ ms\n"),
                out);
        assertFalse(out.contains("::error"), out);
    }

    @Test
    public void test_skipped_and_todo_tests_pass_the_run() throws IOException {
        file("tests/a.test.js", "a", report(1, PASSED, SKIPPED, TODO), "one");
        assertEquals(ClientException.OK, test());
        assertTrue(out().matches("(?s).*tests 3, passed 1, failed 0, skipped 1, todo 1, files 1, \\d+ ms\n"), out());
    }

    @Test
    public void test_log_lines_dropped_by_the_server_are_reported_as_such() throws IOException {
        file("tests/a.test.js", "a", report(10, FAILED.replace("[1,4]", "[5,9]")), "seven", "eight", "nine");
        assertEquals(ClientException.FAILED, test());
        assertTrue(out().contains("    | (2 earlier log lines were dropped)\n    | seven\n    | eight\n"), out());
    }

    @Test
    public void test_a_run_that_fails_is_a_file_error() throws IOException {
        file("tests/a.test.js", "a", report(0, PASSED));
        file("tests/bad.test.js", "bad", "null");
        replies.put("bad",
                "{\"type\":\"RUN_SCRIPT\",\"status\":\"ERROR\",\"message\":\"SyntaxError: Unexpected token\","
                        + "\"errorCode\":\"400-9\",\"logs\":[\"before\"]}");

        assertEquals(ClientException.FAILED, test());

        assertTrue(out().contains("ERROR tests/bad.test.js: 400-9 SyntaxError: Unexpected token\n    | before\n"),
                out());
        assertTrue(out().contains("files 2, file errors 1,"), out());
    }

    @Test
    public void test_a_result_that_is_not_a_report_is_a_file_without_tests() throws IOException {
        file("tests/a.test.js", "a", "1");
        assertEquals(ClientException.OK, test());
        assertTrue(out().contains("NO TESTS tests/a.test.js\n"), out());
        assertTrue(out().contains("tests 0, passed 0"), out());
    }

    @Test
    public void test_no_test_file_is_a_failure_and_a_missing_path_too() throws IOException {
        Files.createDirectories(work.resolve("tests"));
        assertEquals(ClientException.FAILED, test());
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("no .test.js file found under"));
        assertTrue(scriptsSent().isEmpty());

        final var missing = assertThrows(ClientException.class, () -> test("nowhere"));
        assertEquals(ClientException.FAILED, missing.exitCode());
        assertTrue(missing.getMessage().contains("cannot find"), missing.getMessage());
    }

    @Test
    public void test_name_patterns_go_in_the_args() throws IOException {
        file("tests/a.test.js", "a", report(0, PASSED));
        assertEquals(ClientException.OK, test(Map.of(), List.of("^pricing > a$", "b"), null));
        final var args = server.requests().getFirst().get("args").asJsonObject();
        assertEquals(List.of("^pricing > a$", "b"), DumpScope.stringsOf(args, "testNamePatterns"));
    }

    @Test
    public void test_github_annotations_only_with_github_actions_and_escaped() throws IOException {
        final var odd = FAILED.replace("[\"pricing\",\"rounds\"]", "[\"50%, off: a\",\"rounds\"]");
        file("tests/a.test.js", "a", report(4, odd));
        file("tests/b.test.js", "b", "null");
        replies.put("b", "{\"type\":\"RUN_SCRIPT\",\"status\":\"ERROR\",\"message\":\"boom\\r\\nagain\","
                + "\"errorCode\":\"408-1\",\"logs\":[]}");

        assertEquals(ClientException.FAILED, test(Map.of("GITHUB_ACTIONS", "true"), List.of(), null));

        final var out = out();
        assertTrue(out.contains("::error file=tests/a.test.js,line=14,title=50%25%2C off%3A a > rounds::"
                + "AssertionError: Expected values to be strictly equal:%0A%0A90 !== 95%0A\n"), out);
        assertTrue(out.contains("::error file=tests/b.test.js,title=tests/b.test.js::408-1 boom%0D%0Aagain\n"), out);
    }

    @Test
    public void test_junit_is_written_when_asked() throws IOException {
        file("tests/a.test.js", "a", report(1, PASSED), "one");
        final var junit = work.resolve("out/junit.xml");
        assertEquals(ClientException.OK, test(Map.of(), List.of(), junit.toString()));
        final var xml = Files.readString(junit, StandardCharsets.UTF_8);
        assertTrue(xml.contains("<testcase classname=\""), xml);
        assertTrue(xml.contains("name=\"applies the discount\""), xml);
        assertNull(server.requests().getFirst().get("args"));
    }

    @Test
    public void test_a_malformed_report_is_a_file_error_and_odd_entries_are_read_leniently() throws IOException {
        file("tests/a.test.js", "a", "{\"tests\":[{\"name\":\"x\",\"path\":[1]}],\"summary\":{}}");
        file("tests/b.test.js", "b",
                "{\"tests\":[{\"name\":\"y\",\"status\":\"weird\",\"logRange\":[0]},{\"name\":\"z\"},7],"
                        + "\"summary\":{},\"logLinesEmitted\":0}");

        assertEquals(ClientException.FAILED, test());

        final var out = out();
        assertTrue(out.contains("ERROR tests/a.test.js: the server's reply has an unexpected path\n"), out);
        assertTrue(out.contains("  FAIL y (0 ms)\n    failed\n  FAIL z (0 ms)\n    failed\n"), out);
    }

    @Test
    public void test_a_server_that_hangs_up_is_unreachable() throws IOException {
        file("tests/a.test.js", "a", report(0));
        replies.put("a", FakeLineServer.HANG_UP);
        final var failure = assertThrows(ClientException.class, this::test);
        assertEquals(ClientException.UNREACHABLE, failure.exitCode());
    }
}
