package org.ccg.mpp.unit.client.mcp;

import static org.ccg.mpp.unit.client.mcp.McpHarness.call;
import static org.ccg.mpp.unit.client.mcp.McpHarness.errorCode;
import static org.ccg.mpp.unit.client.mcp.McpHarness.isError;
import static org.ccg.mpp.unit.client.mcp.McpHarness.text;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.ccg.mpp.client.mcp.JsonRpc;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class LocalFileToolsTest {
    private static final EJson eJson = IocContainer.get(EJson.class);
    @TempDir
    Path root;
    @TempDir
    Path elsewhere;
    private McpHarness mcp;
    private FakeFileTree tree;

    @BeforeEach
    void setUp() throws IOException {
        mcp = new McpHarness().withArgs("--local-root", root.toString());
        tree = new FakeFileTree();
        tree.serveOn(mcp.server);
    }

    @AfterEach
    void tearDown() throws IOException {
        mcp.close();
    }

    private void write(Path file, String content) throws IOException {
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean canSymlink(Path folder) {
        try {
            Files.delete(Files.createSymbolicLink(folder.resolve("probe"), folder));
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }

    @Test
    public void test_upload_directory_sends_folders_then_staged_files() throws IOException {
        write(root.resolve("site/index.html"), "<h1>hi</h1>");
        write(root.resolve("site/css/app.css"), "body{}");
        final var reply = mcp.single(call(1, "upload_directory",
                "{\"localPath\":\"site\",\"project\":\"shop\",\"remotePath\":\"/public\"}"));
        assertFalse(isError(reply), text(reply));
        assertTrue(text(reply).startsWith("uploaded 2 files"));
        assertArrayEquals(bytes("<h1>hi</h1>"), tree.files().get("/public/index.html"));
        assertArrayEquals(bytes("body{}"), tree.files().get("/public/css/app.css"));
        final var types = mcp.server.types();
        assertTrue(types.indexOf("MAKE_DIRECTORY") < types.indexOf("WRITE_FILE"));
        assertTrue(types.contains("MOVE_FILE"));
    }

    @Test
    public void test_upload_directory_deletes_extras_when_asked() throws IOException {
        tree.file("/public/old.txt", bytes("old"));
        write(root.resolve("site/new.txt"), "new");
        final var reply = mcp.single(call(1, "upload_directory",
                "{\"localPath\":\"site\",\"project\":\"shop\",\"remotePath\":\"/public\",\"deleteExtra\":true}"));
        assertFalse(isError(reply), text(reply));
        assertFalse(tree.files().containsKey("/public/old.txt"));
        assertTrue(tree.files().containsKey("/public/new.txt"));
    }

    @Test
    public void test_upload_directory_refuses_escaping_symlinked_file() throws IOException {
        assumeTrue(canSymlink(root));
        write(elsewhere.resolve("secret.txt"), "secret");
        write(root.resolve("site/index.html"), "ok");
        Files.createSymbolicLink(root.resolve("site/leak.txt"), elsewhere.resolve("secret.txt"));
        final var reply = mcp.single(call(1, "upload_directory",
                "{\"localPath\":\"site\",\"project\":\"shop\",\"remotePath\":\"/public\"}"));
        assertTrue(isError(reply));
        assertTrue(text(reply).contains("outside the local root"));
        assertTrue(tree.files().isEmpty());
    }

    @Test
    public void test_upload_directory_refuses_a_file_and_an_outside_path() throws IOException {
        write(root.resolve("a.txt"), "a");
        assertTrue(text(mcp.single(
                call(1, "upload_directory", "{\"localPath\":\"a.txt\",\"project\":\"shop\",\"remotePath\":\"/p\"}")))
                .contains("not a local directory"));
        assertTrue(text(mcp.single(
                call(1, "upload_directory", "{\"localPath\":\"..\",\"project\":\"shop\",\"remotePath\":\"/p\"}")))
                .contains("outside the local root"));
    }

    @Test
    public void test_download_directory_refuses_overwrite_without_flag() throws IOException {
        tree.file("/public/index.html", bytes("remote"));
        write(root.resolve("copy/index.html"), "local");
        final var refused = mcp.single(call(1, "download_directory",
                "{\"remotePath\":\"/public\",\"project\":\"shop\",\"localPath\":\"copy\"}"));
        assertTrue(isError(refused));
        assertEquals("local", Files.readString(root.resolve("copy/index.html")));
        final var replaced = mcp.single(call(1, "download_directory",
                "{\"remotePath\":\"/public\",\"project\":\"shop\",\"localPath\":\"copy\",\"overwrite\":true}"));
        assertFalse(isError(replaced), text(replaced));
        assertEquals("remote", Files.readString(root.resolve("copy/index.html")));
    }

    @Test
    public void test_upload_file_chunks_through_staged_write() throws IOException {
        write(root.resolve("app.js"), "console.log(1)");
        final var reply = mcp.single(call(1, "upload_file",
                "{\"localPath\":\"app.js\",\"project\":\"shop\",\"remotePath\":\"public/app.js\"}"));
        assertFalse(isError(reply), text(reply));
        assertTrue(text(reply).contains("to shop:/public/app.js"));
        assertArrayEquals(bytes("console.log(1)"), tree.files().get("/public/app.js"));
        assertEquals(1, tree.files().size());
    }

    @Test
    public void test_upload_file_refuses_a_folder_and_a_bad_remote_path() throws IOException {
        Files.createDirectories(root.resolve("dir"));
        write(root.resolve("a.txt"), "a");
        assertTrue(text(mcp
                .single(call(1, "upload_file", "{\"localPath\":\"dir\",\"project\":\"shop\",\"remotePath\":\"/x\"}")))
                .contains("not a local file"));
        assertTrue(text(mcp.single(
                call(1, "upload_file", "{\"localPath\":\"a.txt\",\"project\":\"shop\",\"remotePath\":\"/a:b\"}")))
                .contains("not a valid file path"));
    }

    @Test
    public void test_upload_file_abandons_the_staged_sibling_on_failure() throws IOException {
        write(root.resolve("a.txt"), "a");
        mcp.server.respond("MOVE_FILE", ignored -> "{\"type\":\"MOVE_FILE\",\"status\":\"ERROR\",\"message\":\"no\","
                + "\"errorCode\":\"409-21\"}");
        final var reply = mcp.single(
                call(1, "upload_file", "{\"localPath\":\"a.txt\",\"project\":\"shop\",\"remotePath\":\"/a.txt\"}"));
        assertTrue(isError(reply));
        assertTrue(mcp.server.types().contains("DELETE_FILE"));
        assertTrue(tree.files().isEmpty());
    }

    @Test
    public void test_download_file_writes_one_file() throws IOException {
        tree.file("/public/app.js", bytes("remote"));
        final var reply = mcp.single(call(1, "download_file",
                "{\"project\":\"shop\",\"remotePath\":\"/public/app.js\",\"localPath\":\"out/app.js\"}"));
        assertFalse(isError(reply), text(reply));
        assertEquals("remote", Files.readString(root.resolve("out/app.js")));
        final var again = mcp.single(call(1, "download_file",
                "{\"project\":\"shop\",\"remotePath\":\"/public/app.js\",\"localPath\":\"out/app.js\"}"));
        assertTrue(text(again).contains("already exists"));
    }

    @Test
    public void test_download_file_of_a_missing_file_is_an_error() {
        final var reply = mcp.single(call(1, "download_file",
                "{\"project\":\"shop\",\"remotePath\":\"/nope.txt\",\"localPath\":\"nope.txt\"}"));
        assertTrue(isError(reply));
        assertTrue(text(reply).contains("there is no file /nope.txt"));
        assertTrue(text(mcp
                .single(call(1, "download_file", "{\"project\":\"shop\",\"remotePath\":\"/a:b\",\"localPath\":\"x\"}")))
                .contains("not a valid file path"));
    }

    @Test
    public void test_missing_or_mistyped_argument_is_invalid_params() {
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(call(1, "upload_file", "{\"project\":\"shop\"}"))));
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(call(1, "download_directory",
                "{\"remotePath\":\"/p\",\"project\":\"shop\",\"localPath\":\"c\",\"overwrite\":\"yes\"}"))));
    }

    @Test
    public void test_session_info_reports_user_root_and_transaction() throws IOException {
        final var reply = mcp.single(call(1, "session_info", "{}"));
        final var info = eJson.fromJson(text(reply), JsonObject.class);
        assertEquals("alice", info.get("username").asJsonString().getValue());
        assertEquals(root.toRealPath().toString(), info.get("localRoot").asJsonString().getValue());
        assertFalse(info.get("admin").asJsonBoolean().getValue());
        assertFalse(info.get("transactionOpen").asJsonBoolean().getValue());
        assertFalse(info.get("tlsEnabled").asJsonBoolean().getValue());
        assertEquals(mcp.server.port(), info.get("port").asJsonNumber().getValue().intValue());
    }

    @Test
    public void test_unusable_local_root_refuses_every_local_tool() throws IOException {
        try (var missingRoot = new McpHarness().withArgs("--local-root", root.resolve("missing").toString())) {
            final var reply = missingRoot
                    .single(call(1, "upload_file", "{\"localPath\":\"a\",\"project\":\"shop\",\"remotePath\":\"/a\"}"));
            assertTrue(isError(reply));
            assertTrue(text(reply).contains("is not a directory"));
        }
    }
}
