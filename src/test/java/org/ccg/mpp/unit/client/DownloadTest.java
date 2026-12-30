package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientMain;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Download;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class DownloadTest {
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

    private int download(String remote, String... extra) {
        final var args = new ArrayList<>(List.of("--download", remote, "--project", "shop", "--to", local.toString(),
                "--port", String.valueOf(server.port()), "--password", "pw"));
        args.addAll(List.of(extra));
        return ClientMain.run(args.toArray(String[]::new), Map.of(), new ByteArrayInputStream(new byte[0]),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
    }

    private String err() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    private static byte[] pattern(int size) {
        final var bytes = new byte[size];
        for (var i = 0; i < size; i++) {
            bytes[i] = (byte) (i * 13);
        }
        return bytes;
    }

    @Test
    public void test_a_folder_is_downloaded_with_its_empty_folders_over_paged_listings() throws IOException {
        final var big = pattern(CHUNK + 11);
        tree.file("/site/index.html", "<h1>hi</h1>".getBytes(StandardCharsets.UTF_8)).file("/site/css/app.css", big)
                .folder("/site/empty").file("/outside.txt", new byte[]{1}).pagedBy(2);

        assertEquals(ClientException.OK, download("/site/"));

        assertArrayEquals(big, Files.readAllBytes(local.resolve("css").resolve("app.css")));
        assertEquals("<h1>hi</h1>", Files.readString(local.resolve("index.html")));
        assertTrue(Files.isDirectory(local.resolve("empty")));
        assertFalse(Files.exists(local.resolve("outside.txt")));
        assertTrue(err().contains("downloaded 2 files (" + (big.length + 11) + " bytes) from shop:/site"), err());
    }

    @Test
    public void test_an_existing_local_file_stops_it_unless_forced() throws IOException {
        tree.file("/site/a.txt", new byte[]{1, 2, 3});
        Files.write(local.resolve("a.txt"), new byte[]{9});

        assertEquals(ClientException.FAILED, download("/site"));
        assertTrue(err().contains("already exists; pass --overwrite"), err());
        assertArrayEquals(new byte[]{9}, Files.readAllBytes(local.resolve("a.txt")));

        assertEquals(ClientException.OK, download("/site", "--overwrite"));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(local.resolve("a.txt")));
    }

    @Test
    public void test_a_file_that_changes_mid_read_is_read_again_and_one_that_keeps_changing_fails() throws IOException {
        final var content = pattern(CHUNK * 2);
        tree.file("/site/moving.bin", content).changingAfterFirstRead("/site/moving.bin", 1);

        assertEquals(ClientException.OK, download("/site"));
        assertTrue(err().contains("changed while downloading, starting it again"), err());
        assertArrayEquals(content, Files.readAllBytes(local.resolve("moving.bin")));

        tree.changingAfterFirstRead("/site/moving.bin", 10);
        assertEquals(ClientException.FAILED, download("/site", "--overwrite"));
        assertTrue(err().contains("kept changing"), err());
    }

    @Test
    public void test_a_file_deleted_meanwhile_is_skipped_with_a_note() throws IOException {
        tree.file("/site/gone.txt", new byte[]{1}).file("/site/kept.txt", new byte[]{2})
                .vanishingOnRead("/site/gone.txt");

        assertEquals(ClientException.OK, download("/site"));

        assertFalse(Files.exists(local.resolve("gone.txt")));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(local.resolve("kept.txt")));
        assertTrue(err().contains("was deleted meanwhile"), err());
    }

    @Test
    public void test_a_missing_remote_folder_fails() {
        assertEquals(ClientException.FAILED, download("/nothing"));
        assertTrue(err().contains("there is no directory /nothing in project shop"), err());
        assertEquals(ClientException.FAILED, download("/bad*name"));
    }

    @Test
    public void test_download_file_restarts_on_change_and_refuses_to_replace() throws IOException {
        final var content = pattern(CHUNK * 2);
        tree.file("/site/moving.bin", content).changingAfterFirstRead("/site/moving.bin", 1);
        final var target = local.resolve("one/moving.bin");
        try (var connection = server.connect()) {
            final var transfer = new ClientOptions.Transfer("/site/moving.bin", "shop", target.toString(), false,
                    false);
            final var download = new Download(connection, transfer,
                    new PrintStream(stderr, true, StandardCharsets.UTF_8));
            assertEquals(content.length, download.downloadFile("/site/moving.bin", target));
            assertArrayEquals(content, Files.readAllBytes(target));
            assertTrue(err().contains("starting it again"), err());
            final var refusal = assertThrows(ClientException.class,
                    () -> download.downloadFile("/site/moving.bin", target));
            assertTrue(refusal.getMessage().contains("already exists"));
        }
    }
}
