package org.ccg.mpp.fs.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ResourceKeyFileTest {
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\n";

    @TempDir
    Path tmp;

    @Test
    public void test_a_new_file_and_its_folder_are_owner_only() throws IOException {
        assumeTrue(OwnerOnlyFiles.supported());
        final var folder = tmp.resolve("certs");
        final var file = folder.resolve("resources.key.tmp");

        assertEquals(Creation.OWNER_ONLY, ResourceKeyFile.createFolder(folder, true));
        assertEquals(Creation.OWNER_ONLY, ResourceKeyFile.writeNew(file, KEY, true));

        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(folder)));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals(KEY, ResourceKeyFile.read(file));
    }

    @Test
    public void test_a_file_that_already_exists_is_never_written() throws IOException {
        final var file = Files.writeString(tmp.resolve("resources.key.tmp"), "kept\n");

        assertThrows(FileAlreadyExistsException.class, () -> ResourceKeyFile.writeNew(file, KEY, true));

        assertEquals("kept\n", ResourceKeyFile.read(file));
    }

    @Test
    public void test_a_filesystem_without_permissions_still_gets_the_file() throws IOException {
        final var folder = tmp.resolve("plain");

        assertEquals(Creation.NOT_SUPPORTED, ResourceKeyFile.createFolder(folder, false));
        assertEquals(Creation.NOT_SUPPORTED, ResourceKeyFile.writeNew(folder.resolve("resources.key"), KEY, false));

        assertEquals(KEY, ResourceKeyFile.read(folder.resolve("resources.key")));
    }

    @Test
    public void test_a_move_never_replaces_an_existing_key() throws IOException {
        final var kept = Files.writeString(tmp.resolve("resources.key"), "kept\n");
        final var temp = Files.writeString(tmp.resolve("resources.key.tmp"), KEY);
        final var fresh = tmp.resolve("fresh.key");

        assertFalse(ResourceKeyFile.moveIfAbsent(temp, kept));
        assertEquals("kept\n", ResourceKeyFile.read(kept));
        assertTrue(ResourceKeyFile.moveIfAbsent(temp, fresh));
        assertEquals(KEY, ResourceKeyFile.read(fresh));
        assertFalse(ResourceKeyFile.exists(temp));
        ResourceKeyFile.delete(fresh);
        ResourceKeyFile.delete(fresh);
        assertFalse(ResourceKeyFile.exists(fresh));
    }

    @Test
    public void test_an_unreadable_key_is_reported() {
        final var missing = tmp.resolve("absent.key");

        assertFalse(ResourceKeyFile.exists(missing));
        assertThrows(IOException.class, () -> ResourceKeyFile.read(missing));
        assertThrows(IOException.class, () -> ResourceKeyFile.read(tmp));
    }
}
