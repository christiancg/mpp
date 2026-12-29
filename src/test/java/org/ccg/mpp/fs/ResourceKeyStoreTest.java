package org.ccg.mpp.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.ccg.mpp.fs.io.OwnerOnlyFiles;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ResourceKeyStoreTest {
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\n";
    private static final String TEMP = "resources.key.tmp";

    @TempDir
    Path tmp;

    private RecordingForcer recorder;

    @AfterEach
    public void tearDown() throws Exception {
        if (recorder != null) {
            recorder.close();
        }
    }

    private static String modeOf(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    @Test
    public void test_the_key_and_its_folder_are_created_owner_only() throws IOException {
        assumeTrue(OwnerOnlyFiles.supported());
        final var keyFile = tmp.resolve("certs").resolve("resources.key");

        assertEquals(Creation.OWNER_ONLY, ResourceKeyStore.create(keyFile, KEY));

        assertEquals("rwx------", modeOf(keyFile.getParent()));
        assertEquals("rw-------", modeOf(keyFile));
        assertTrue(ResourceKeyStore.exists(keyFile));
        assertEquals(KEY, ResourceKeyStore.read(keyFile));
        assertFalse(Files.exists(keyFile.resolveSibling(TEMP)));
    }

    @Test
    public void test_an_existing_key_is_never_rewritten() throws IOException {
        final var keyFile = Files.writeString(tmp.resolve("resources.key"), "kept\n");

        assertEquals(Creation.ALREADY_EXISTED, ResourceKeyStore.create(keyFile, KEY));

        assertEquals("kept\n", ResourceKeyStore.read(keyFile));
    }

    @Test
    public void test_a_filesystem_without_permissions_still_gets_the_key() throws IOException {
        final var keyFile = tmp.resolve("plain").resolve("resources.key");

        assertEquals(Creation.NOT_SUPPORTED, ResourceKeyStore.create(keyFile, KEY, false));

        assertEquals(KEY, ResourceKeyStore.read(keyFile));
    }

    @Test
    public void test_a_stale_temp_file_is_replaced() throws IOException {
        final var keyFile = tmp.resolve("resources.key");
        Files.writeString(tmp.resolve(TEMP), "torn");

        ResourceKeyStore.create(keyFile, KEY);

        assertEquals(KEY, ResourceKeyStore.read(keyFile));
        assertFalse(Files.exists(tmp.resolve(TEMP)));
    }

    @Test
    @RequiresDirectorySync
    public void test_the_key_its_folder_and_every_created_level_are_forced() throws Exception {
        recorder = RecordingForcer.install(true);
        final var outer = tmp.resolve("outer");
        final var folder = outer.resolve("certs");

        ResourceKeyStore.create(folder.resolve("resources.key"), KEY);

        assertEquals(List.of(normalized(tmp), normalized(outer), normalized(folder.resolve(TEMP)), normalized(folder)),
                recorder.forced());
    }

    @Test
    public void test_nothing_is_forced_with_sync_writes_off() throws Exception {
        recorder = RecordingForcer.install(false);
        final var keyFile = tmp.resolve("certs").resolve("resources.key");

        ResourceKeyStore.create(keyFile, KEY);

        assertEquals(KEY, ResourceKeyStore.read(keyFile));
        assertEquals(List.of(), recorder.forced());
    }

    @Test
    public void test_a_failed_force_of_the_key_removes_it_and_fails() throws Exception {
        recorder = RecordingForcer.install(true).failingFiles();
        final var keyFile = tmp.resolve("resources.key");

        final var failure = assertThrows(IOException.class, () -> ResourceKeyStore.create(keyFile, KEY));

        assertTrue(failure.getMessage().contains("could not be forced to the device"), failure.getMessage());
        assertFalse(Files.exists(keyFile));
        assertFalse(Files.exists(tmp.resolve(TEMP)));
    }

    @Test
    @RequiresDirectorySync
    public void test_a_failed_sync_of_the_key_folder_removes_the_key_and_fails() throws Exception {
        recorder = RecordingForcer.install(true).failingFolders();
        final var keyFile = tmp.resolve("resources.key");

        final var failure = assertThrows(IOException.class, () -> ResourceKeyStore.create(keyFile, KEY));

        assertTrue(failure.getMessage().contains("its directory could not be synced"), failure.getMessage());
        assertFalse(Files.exists(keyFile));
        assertFalse(Files.exists(tmp.resolve(TEMP)));
    }

    @Test
    @RequiresDirectorySync
    public void test_a_failed_sync_of_a_created_folder_level_removes_the_levels_and_fails() throws Exception {
        recorder = RecordingForcer.install(true).failingFolders();
        final var outer = tmp.resolve("outer");
        final var keyFile = outer.resolve("certs").resolve("resources.key");

        final var failure = assertThrows(IOException.class, () -> ResourceKeyStore.create(keyFile, KEY));

        assertTrue(failure.getMessage().contains("could not be synced to the device, so it was removed"),
                failure.getMessage());
        assertFalse(Files.exists(outer), "a level whose creation was never synced is not left for the next start");
    }

    @Test
    public void test_a_path_without_a_folder_is_refused() {
        final var root = tmp.toAbsolutePath().getRoot();

        final var failure = assertThrows(IOException.class, () -> ResourceKeyStore.create(root, KEY));

        assertTrue(failure.getMessage().contains("names no file inside a directory"), failure.getMessage());
    }

    private static Path normalized(Path path) {
        return path.toAbsolutePath().normalize();
    }
}
