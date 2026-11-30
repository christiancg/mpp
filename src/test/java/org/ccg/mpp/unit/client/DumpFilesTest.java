package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Dump;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.ccg.mpp.unit.client.support.FakeSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DumpFilesTest {
    private static final int CHUNK = 3 * 1024 * 1024;
    private final EJson eJson = IocContainer.get(EJson.class);
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private FakeLineServer server;
    private FakeFileTree tree;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        new FakeSource().project("shop", "orders").documents("shop", "orders", 2, 4).serveOn(server);
        tree = new FakeFileTree();
        tree.serveOn(server);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private int dump(String... args) throws IOException {
        final var all = new ArrayList<>(List.of("--dump"));
        all.addAll(List.of(args));
        final var options = ClientOptions.parse(all.toArray(String[]::new), Map.of());
        try (var connection = server.connect()) {
            return new Dump(connection, options, stdout, new PrintStream(stderr, true, StandardCharsets.UTF_8)).run();
        }
    }

    private List<JsonObject> emitted() {
        final var requests = new ArrayList<JsonObject>();
        for (final var line : stdout.toString(StandardCharsets.UTF_8).lines().toList()) {
            requests.add(eJson.fromJson(line, JsonObject.class));
        }
        return requests;
    }

    private List<String> types() {
        return emitted().stream().map(request -> Connection.stringOf(request, "type")).toList();
    }

    private String err() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    private static byte[] pattern(int size) {
        final var bytes = new byte[size];
        for (var i = 0; i < size; i++) {
            bytes[i] = (byte) (i * 3);
        }
        return bytes;
    }

    private FakeFileTree replay() throws IOException {
        final var target = new FakeFileTree();
        try (var restoreServer = new FakeLineServer(); var connection = restoreServer.connect()) {
            target.serveOn(restoreServer);
            for (final var request : emitted()) {
                if (String.valueOf(Connection.stringOf(request, "type"))
                        .matches("WRITE_FILE|MOVE_FILE|MAKE_DIRECTORY|DELETE_FILE")) {
                    assertTrue(Connection.isOk(connection.send(request)), request.toString());
                }
            }
        }
        return target;
    }

    @Test
    public void test_files_follow_the_definitions_and_restore_byte_for_byte() throws IOException {
        final var big = pattern(CHUNK * 2 + 9);
        tree.file("/public/index.html", "<h1>hi</h1>".getBytes(StandardCharsets.UTF_8))
                .file("/public/media/big.bin", big).file("/empty.txt", new byte[0]).folder("/drafts");

        assertEquals(ClientException.OK, dump());

        final var types = types();
        assertTrue(types.indexOf("MAKE_DIRECTORY") > types.lastIndexOf("BULK_SAVE"), types.toString());
        assertEquals(List.of("CREATE", "APPEND", "APPEND"),
                emitted().stream()
                        .filter(r -> String.valueOf(Connection.stringOf(r, "path"))
                                .startsWith("/public/media/.big.bin.upload-"))
                        .map(r -> Connection.stringOf(r, "mode")).toList());
        final var restored = replay();
        assertArrayEquals(big, restored.files().get("/public/media/big.bin"));
        assertArrayEquals(new byte[0], restored.files().get("/empty.txt"));
        assertTrue(restored.folders().contains("/drafts"));
        assertEquals(3, restored.files().size(), restored.files().keySet().toString());
        assertTrue(err().contains("shop: 3 files, " + (big.length + 11) + " bytes"), err());
    }

    @Test
    public void test_no_files_and_a_partial_dump_leave_them_out() throws IOException {
        tree.file("/a.txt", new byte[]{1});

        assertEquals(ClientException.OK, dump("--no-files"));
        assertTrue(types().stream().noneMatch(type -> type.endsWith("_FILE") || type.equals("MAKE_DIRECTORY")));

        stdout.reset();
        assertEquals(ClientException.OK, dump("--collections", "shop.orders"));
        assertTrue(types().stream().noneMatch(type -> type.endsWith("_FILE")));
    }

    @Test
    public void test_a_file_changing_mid_read_is_abandoned_and_dumped_again() throws IOException {
        final var content = pattern(CHUNK + 1);
        tree.file("/moving.bin", content).changingAfterFirstRead("/moving.bin", 1);

        assertEquals(ClientException.OK, dump());

        assertEquals(1, types().stream().filter("DELETE_FILE"::equals).count(), types().toString());
        final var restored = replay();
        assertArrayEquals(content, restored.files().get("/moving.bin"));
        assertEquals(1, restored.files().size(), restored.files().keySet().toString());
    }

    @Test
    public void test_a_file_deleted_meanwhile_is_left_out_and_forbidden_files_are_skipped() throws IOException {
        tree.file("/gone.txt", new byte[]{1}).vanishingOnRead("/gone.txt");
        assertEquals(ClientException.OK, dump());
        assertTrue(err().contains("was not dumped: it was deleted meanwhile"), err());
        assertTrue(replay().files().isEmpty());

        server.respond("LIST_FILES", _ -> FakeLineServer.error("LIST_FILES", "FORBIDDEN", "403-1"));
        assertEquals(ClientException.OK, dump());
        assertTrue(err().contains("the files of shop were not dumped"), err());
    }
}
