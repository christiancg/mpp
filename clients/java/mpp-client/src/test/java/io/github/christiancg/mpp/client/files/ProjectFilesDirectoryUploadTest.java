package io.github.christiancg.mpp.client.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.testing.RecordingChannel;
import io.github.christiancg.mpp.client.testing.TestContexts;
import io.github.christiancg.mpp.testsupport.FakeServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.node.ObjectNode;

public class ProjectFilesDirectoryUploadTest {
    private static final String STAGING = "\\.[^/]+\\.upload-[A-Za-z0-9]{8}";

    private final RecordingChannel channel = new RecordingChannel();
    private final ProjectFiles files = new ProjectFiles(TestContexts.recording(channel), "shop");

    @TempDir
    Path local;

    private void write(String relative, String content) throws IOException {
        final var file = local.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content);
    }

    private List<String> calls() {
        final var calls = new ArrayList<String>();
        for (final var request : channel.requests()) {
            final var type = request.get("type").asString();
            switch (type) {
                case "WRITE_FILE" -> calls.add(type + " " + request.get("mode").asString());
                case "MOVE_FILE" -> calls.add(type + " " + request.get("to").asString());
                case "DELETE_FILE" ->
                    calls.add(type + " " + request.get("path").asString() + " " + request.get("recursive").asBoolean());
                default -> calls.add(type + " " + request.get("path").asString());
            }
        }
        return calls;
    }

    private String contentWrittenTo(String target) {
        final var requests = channel.requests();
        for (var i = 0; i < requests.size(); i++) {
            final var request = requests.get(i);
            if ("MOVE_FILE".equals(request.get("type").asString()) && target.equals(request.get("to").asString())) {
                final var staging = request.get("from").asString();
                assertTrue(staging.substring(staging.lastIndexOf('/') + 1).matches(STAGING), staging);
                final var write = requests.get(i - 1);
                assertEquals(staging, write.get("path").asString());
                return new String(Base64.getDecoder().decode(write.get("content").asString()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("nothing was moved to " + target);
    }

    @Test
    public void test_directories_come_first_in_path_order_then_every_file_through_a_staged_upload() throws IOException {
        write("b.txt", "bee");
        write("a/x.txt", "ex");
        write("a-b.txt", "dash");
        Files.createDirectories(local.resolve("a/c"));
        Files.createDirectories(local.resolve("z"));
        final var result = files.uploadDirectory(local, "/site");
        assertEquals(new DirectoryUploadResult(3, 0), result);
        assertEquals(List.of("MAKE_DIRECTORY /site", "MAKE_DIRECTORY /site/a", "MAKE_DIRECTORY /site/a/c",
                "MAKE_DIRECTORY /site/z", "WRITE_FILE CREATE", "MOVE_FILE /site/a-b.txt", "WRITE_FILE CREATE",
                "MOVE_FILE /site/a/x.txt", "WRITE_FILE CREATE", "MOVE_FILE /site/b.txt"), calls());
        assertTrue(channel.requests().get(0).get("createParents").asBoolean());
        assertTrue(channel.requests().get(5).get("overwrite").asBoolean());
        assertEquals("dash", contentWrittenTo("/site/a-b.txt"));
        assertEquals("ex", contentWrittenTo("/site/a/x.txt"));
        assertEquals("bee", contentWrittenTo("/site/b.txt"));
    }

    @Test
    public void test_an_empty_directory_only_creates_the_remote_directory() throws IOException {
        assertEquals(new DirectoryUploadResult(0, 0), files.uploadDirectory(local, "/empty"));
        assertEquals(List.of("MAKE_DIRECTORY /empty"), calls());
    }

    @Test
    public void test_the_remote_directory_is_normalised_and_the_root_takes_files_directly() throws IOException {
        write("deep/one.txt", "1");
        files.uploadDirectory(local, "site//");
        assertEquals(List.of("MAKE_DIRECTORY /site", "MAKE_DIRECTORY /site/deep", "WRITE_FILE CREATE",
                "MOVE_FILE /site/deep/one.txt"), calls());
        channel.requests().clear();
        files.uploadDirectory(local, "a/./b/../c//");
        assertEquals(List.of("MAKE_DIRECTORY /a/c", "MAKE_DIRECTORY /a/c/deep", "WRITE_FILE CREATE",
                "MOVE_FILE /a/c/deep/one.txt"), calls());
        channel.requests().clear();
        files.uploadDirectory(local, "/x/..");
        assertEquals("/", channel.requests().get(0).get("path").asString());
        channel.requests().clear();
        files.uploadDirectory(local, "../x/../../y");
        assertEquals("/../../y", channel.requests().get(0).get("path").asString());
        channel.requests().clear();
        files.uploadDirectory(local, "/");
        assertEquals(
                List.of("MAKE_DIRECTORY /", "MAKE_DIRECTORY /deep", "WRITE_FILE CREATE", "MOVE_FILE /deep/one.txt"),
                calls());
    }

    @Test
    public void test_a_local_path_that_is_not_a_directory_fails_before_any_request() throws IOException {
        write("file.txt", "x");
        assertThrows(IllegalArgumentException.class, () -> files.uploadDirectory(local.resolve("file.txt"), "/a"));
        assertThrows(IllegalArgumentException.class, () -> files.uploadDirectory(local.resolve("missing"), "/a"));
        assertTrue(channel.requests().isEmpty());
    }

    @Test
    public void test_the_first_failure_stops_the_walk() throws IOException {
        write("a.txt", "a");
        write("b.txt", "b");
        write("c.txt", "c");
        final var writes = new AtomicInteger();
        channel.replyWith(
                request -> "WRITE_FILE".equals(request.get("type").asString()) && writes.incrementAndGet() == 2
                        ? FakeServer.error(request, "ERROR", "413-3")
                        : FakeServer.ok(request));
        final var failure = assertThrows(MppException.class, () -> files.uploadDirectory(local, "/site",
                DirectoryUploadOptions.builder().deleteExtra(true).build()));
        assertEquals("413-3", failure.rawCode().orElseThrow());
        final var calls = calls();
        assertEquals(List.of("MAKE_DIRECTORY /site", "WRITE_FILE CREATE", "MOVE_FILE /site/a.txt", "WRITE_FILE CREATE"),
                calls.subList(0, 4));
        assertEquals(5, calls.size());
        assertTrue(calls.get(4).startsWith("DELETE_FILE /site/.b.txt.upload-"), calls.get(4));
    }

    @Test
    public void test_delete_extra_removes_only_the_top_most_extras_across_pages_and_sums_their_counts()
            throws IOException {
        write("a/x.txt", "x");
        Files.createDirectories(local.resolve("keep"));
        final var pages = List.of(
                page(entry("/site/a", true), entry("/site/a/old.txt", false), entry("/site/a/x.txt", false),
                        entry("/site/gone", true)).put("next", "/site/gone"),
                page(entry("/site/gone-too.txt", false), entry("/site/gone/deep.txt", false), entry("/site/keep", true),
                        entry("/site/stale", true), entry("/site/stale/inner", true),
                        entry("/site/stale/inner/f.txt", false)).putNull("next"));
        final var listCalls = new AtomicInteger();
        channel.replyWith(request -> switch (request.get("type").asString()) {
            case "LIST_FILES" -> pages.get(listCalls.getAndIncrement()).deepCopy();
            case "DELETE_FILE" -> FakeServer.ok(request).put("deletedCount",
                    request.get("recursive").asBoolean() ? request.get("path").asString().length() : 1);
            default -> FakeServer.ok(request);
        });
        final var result = files.uploadDirectory(local, "/site/",
                DirectoryUploadOptions.builder().deleteExtra(true).build());
        final var calls = calls();
        assertEquals(List.of("LIST_FILES /site", "LIST_FILES /site", "DELETE_FILE /site/a/old.txt false",
                "DELETE_FILE /site/gone true", "DELETE_FILE /site/gone-too.txt false", "DELETE_FILE /site/stale true"),
                calls.subList(calls.size() - 6, calls.size()));
        final var list = channel.requests().get(calls.size() - 6);
        assertTrue(list.get("recursive").asBoolean());
        assertFalse(list.has("after"));
        assertEquals("/site/gone", channel.requests().get(calls.size() - 5).get("after").asString());
        assertEquals(new DirectoryUploadResult(1, 1 + "/site/gone".length() + 1 + "/site/stale".length()), result);
    }

    @Test
    public void test_delete_extra_at_the_root_compares_paths_below_the_root() throws IOException {
        write("kept.txt", "k");
        channel.replyWith(request -> switch (request.get("type").asString()) {
            case "MAKE_DIRECTORY" -> FakeServer.ok(request).put("path", "/").put("createdCount", 0);
            case "LIST_FILES" -> page(entry("/extra.txt", false), entry("/kept.txt", false)).putNull("next");
            case "DELETE_FILE" -> FakeServer.ok(request).put("deletedCount", 1);
            default -> FakeServer.ok(request);
        });
        final var result = files.uploadDirectory(local, "", DirectoryUploadOptions.builder().deleteExtra(true).build());
        assertEquals(new DirectoryUploadResult(1, 1), result);
        final var calls = calls();
        assertEquals(List.of("LIST_FILES /", "DELETE_FILE /extra.txt false"),
                calls.subList(calls.size() - 2, calls.size()));
    }

    @Test
    public void test_delete_extra_matches_the_listed_paths_after_dot_segments_are_resolved() throws IOException {
        write("kept.txt", "k");
        channel.replyWith(request -> switch (request.get("type").asString()) {
            case "LIST_FILES" -> page(entry("/site/extra.txt", false), entry("/site/kept.txt", false)).putNull("next");
            case "DELETE_FILE" -> FakeServer.ok(request).put("deletedCount", 1);
            default -> FakeServer.ok(request);
        });
        final var result = files.uploadDirectory(local, "/site/old/../.",
                DirectoryUploadOptions.builder().deleteExtra(true).build());
        assertEquals(new DirectoryUploadResult(1, 1), result);
        final var calls = calls();
        assertEquals("MAKE_DIRECTORY /site", calls.get(0));
        assertEquals(List.of("LIST_FILES /site", "DELETE_FILE /site/extra.txt false"),
                calls.subList(calls.size() - 2, calls.size()));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void test_a_link_to_a_file_is_uploaded_as_that_file_and_a_link_to_a_directory_is_skipped(
            @TempDir Path outside) throws IOException {
        write("real/r.txt", "real");
        Files.writeString(outside.resolve("target.txt"), "linked");
        Files.createDirectories(outside.resolve("directory"));
        Files.writeString(outside.resolve("directory/hidden.txt"), "never");
        Files.createSymbolicLink(local.resolve("file-link.txt"), outside.resolve("target.txt"));
        Files.createSymbolicLink(local.resolve("directory-link"), outside.resolve("directory"));
        Files.createSymbolicLink(local.resolve("real/loop"), local);
        Files.createSymbolicLink(local.resolve("broken"), outside.resolve("none"));
        final var result = files.uploadDirectory(local, "/site");
        assertEquals(new DirectoryUploadResult(2, 0), result);
        assertEquals(List.of("MAKE_DIRECTORY /site", "MAKE_DIRECTORY /site/real", "WRITE_FILE CREATE",
                "MOVE_FILE /site/file-link.txt", "WRITE_FILE CREATE", "MOVE_FILE /site/real/r.txt"), calls());
        assertEquals("linked", contentWrittenTo("/site/file-link.txt"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void test_a_local_link_to_a_directory_is_walked_as_that_directory(@TempDir Path links) throws IOException {
        write("one.txt", "1");
        final var link = Files.createSymbolicLink(links.resolve("site"), local);
        assertEquals(new DirectoryUploadResult(1, 0), files.uploadDirectory(link, "/site"));
        assertEquals("1", contentWrittenTo("/site/one.txt"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void test_an_unreadable_local_directory_fails_before_any_request() throws IOException {
        write("locked/a.txt", "a");
        final var locked = local.resolve("locked");
        Files.setPosixFilePermissions(locked, Set.of());
        try {
            assumeFalse(Files.isReadable(locked), "running with permissions that read any directory");
            assertThrows(AccessDeniedException.class, () -> files.uploadDirectory(local, "/site"));
            assertTrue(channel.requests().isEmpty());
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    public void test_the_options_default_to_keeping_extras() {
        assertFalse(DirectoryUploadOptions.defaults().deleteExtra());
        assertTrue(DirectoryUploadOptions.builder().deleteExtra(true).build().deleteExtra());
    }

    private static ObjectNode entry(String path, boolean directory) {
        return FakeServer.MAPPER.createObjectNode().put("path", path).put("kind", directory ? "DIRECTORY" : "FILE")
                .put("sizeBytes", 1).put("version", "1").put("updatedAt", 1);
    }

    private static ObjectNode page(ObjectNode... entries) {
        final var page = FakeServer.ok(FakeServer.MAPPER.createObjectNode().put("type", "LIST_FILES"));
        final var array = page.putArray("entries");
        for (final var entry : entries) {
            array.add(entry);
        }
        return page;
    }
}
