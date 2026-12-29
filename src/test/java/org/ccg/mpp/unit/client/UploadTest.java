package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientMain;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class UploadTest {
    private static final int CHUNK = 3 * 1024 * 1024;
    @TempDir
    Path local;
    private FakeLineServer server;
    private FakeFileTree tree;
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        tree = new FakeFileTree();
        tree.serveOn(server);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private int upload(String... extra) {
        final var args = new ArrayList<>(List.of("--upload", local.toString(), "--project", "shop", "--to", "/site",
                "--port", String.valueOf(server.port()), "--password", "pw"));
        args.addAll(List.of(extra));
        return ClientMain.run(args.toArray(String[]::new), Map.of(), new ByteArrayInputStream(new byte[0]),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
    }

    private void write(String relative, byte[] content) throws IOException {
        final var file = local.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.write(file, content);
    }

    private String err() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    private List<String> sent(String type) {
        final var found = new ArrayList<String>();
        for (final var request : server.requests()) {
            if (type.equals(Connection.stringOf(request, "type"))) {
                found.add(Connection.stringOf(request, "MOVE_FILE".equals(type) ? "to" : "path"));
            }
        }
        return found;
    }

    @Test
    public void test_a_tree_is_uploaded_folders_first_through_hidden_siblings() throws IOException {
        write("index.html", "<h1>hi</h1>".getBytes(StandardCharsets.UTF_8));
        write("css/app.css", "body{}".getBytes(StandardCharsets.UTF_8));
        write("empty.txt", new byte[0]);
        Files.createDirectories(local.resolve("img/none"));

        assertEquals(ClientException.OK, upload());

        assertEquals(List.of("/site", "/site/css", "/site/img", "/site/img/none"), sent("MAKE_DIRECTORY"));
        assertEquals(List.of("/site/css/app.css", "/site/empty.txt", "/site/index.html"), sent("MOVE_FILE"));
        assertTrue(
                sent("WRITE_FILE").stream()
                        .allMatch(path -> path.matches("/site/(css/)?\\.[^/]+\\.upload-[0-9a-f]{8}")),
                sent("WRITE_FILE").toString());
        assertArrayEquals("body{}".getBytes(StandardCharsets.UTF_8), tree.files().get("/site/css/app.css"));
        assertArrayEquals(new byte[0], tree.files().get("/site/empty.txt"));
        assertTrue(tree.folders().contains("/site/img/none"));
        assertTrue(err().contains("uploaded 3 files (17 bytes) to shop:/site"), err());
    }

    @Test
    public void test_a_large_file_goes_in_chunks_and_arrives_whole() throws IOException {
        final var big = new byte[CHUNK * 2 + 5];
        for (var i = 0; i < big.length; i++) {
            big[i] = (byte) (i * 7);
        }
        write("big.bin", big);

        assertEquals(ClientException.OK, upload());

        final var modes = server.requests().stream().filter(r -> "WRITE_FILE".equals(Connection.stringOf(r, "type")))
                .map(r -> Connection.stringOf(r, "mode")).toList();
        assertEquals(List.of("CREATE", "APPEND", "APPEND"), modes);
        assertArrayEquals(big, tree.files().get("/site/big.bin"));
    }

    @Test
    public void test_a_name_the_grammar_refuses_aborts_before_anything_is_sent() throws IOException {
        write("ok.txt", new byte[]{1});
        write("bad%name.txt", new byte[]{2});

        assertEquals(ClientException.FAILED, upload());

        assertTrue(err().contains("nothing was uploaded: 'bad%name.txt'"), err());
        assertEquals(List.of("AUTHENTICATE", "CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_a_missing_local_folder_or_a_bad_target_fails() throws IOException {
        Files.delete(local);
        assertEquals(ClientException.FAILED, upload());
        assertTrue(err().contains("needs a local directory"), err());
    }

    @Test
    public void test_delete_extra_removes_only_the_top_most_extras_last() throws IOException {
        write("keep.txt", new byte[]{1});
        tree.file("/site/keep.txt", new byte[]{9}).file("/site/old.txt", new byte[]{2})
                .file("/site/gone/deep/x.txt", new byte[]{3}).file("/site/gone-not/y.txt", new byte[]{4})
                .file("/elsewhere.txt", new byte[]{5});

        assertEquals(ClientException.OK, upload("--delete-extra"));

        assertEquals(List.of("/site/gone", "/site/gone-not", "/site/old.txt"), sent("DELETE_FILE"));
        final var types = server.types();
        assertEquals("DELETE_FILE", types.get(types.size() - 2));
        assertTrue(tree.files().containsKey("/elsewhere.txt"));
        assertArrayEquals(new byte[]{1}, tree.files().get("/site/keep.txt"));
        assertFalse(tree.folders().contains("/site/gone"));
        assertTrue(err().contains(", deleted 6"), err());
    }

    @Test
    public void test_a_refused_write_discards_its_sibling_and_fails() throws IOException {
        write("a.txt", new byte[]{1});
        server.respond("MOVE_FILE", _ -> FakeLineServer.error("MOVE_FILE", "CONFLICT", "409-21"));

        assertEquals(ClientException.FAILED, upload());

        assertEquals(1, sent("DELETE_FILE").size());
        assertTrue(sent("DELETE_FILE").getFirst().contains(".a.txt.upload-"), sent("DELETE_FILE").toString());
        assertTrue(tree.files().isEmpty(), tree.files().keySet().toString());
    }
}
