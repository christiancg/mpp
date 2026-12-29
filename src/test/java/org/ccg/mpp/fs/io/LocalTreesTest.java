package org.ccg.mpp.fs.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class LocalTreesTest {
    @TempDir
    Path tmp;

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, text);
    }

    @Test
    public void a_walk_lists_folders_and_files_sorted_and_slash_separated() throws IOException {
        write(tmp.resolve("b.txt"), "b");
        write(tmp.resolve("a").resolve("z.txt"), "z");
        write(tmp.resolve("a").resolve("c").resolve("d.txt"), "d");
        Files.createDirectories(tmp.resolve("empty"));

        final var tree = LocalTrees.walk(tmp);

        assertEquals(List.of("a", "a/c", "empty"), tree.folders());
        assertEquals(List.of("a/c/d.txt", "a/z.txt", "b.txt"), tree.files());
    }

    @Test
    public void a_link_to_a_file_is_a_file_and_a_link_to_a_folder_is_skipped() throws IOException {
        write(tmp.resolve("real").resolve("x.txt"), "x");
        try {
            Files.createSymbolicLink(tmp.resolve("file-link"), tmp.resolve("real").resolve("x.txt"));
            Files.createSymbolicLink(tmp.resolve("directory-link"), tmp.resolve("real"));
            Files.createSymbolicLink(tmp.resolve("broken-link"), tmp.resolve("nowhere"));
        } catch (UnsupportedOperationException | IOException noLinks) {
            assumeTrue(false, "symbolic links are not available here");
        }

        final var tree = LocalTrees.walk(tmp);

        assertEquals(List.of("real"), tree.folders());
        assertEquals(List.of("file-link", "real/x.txt"), tree.files());
    }

    @Test
    public void resolve_maps_a_relative_path_onto_the_root() {
        assertEquals(tmp.resolve("a").resolve("b.txt"), LocalTrees.resolve(tmp, "a/b.txt"));
        assertEquals(tmp, LocalTrees.resolve(tmp, ""));
    }

    @Test
    public void create_makes_the_parents_and_refuses_to_replace_unless_asked() throws IOException {
        final var file = tmp.resolve("deep").resolve("er").resolve("f.bin");
        try (var out = LocalTrees.create(file, false)) {
            out.write(new byte[]{1, 2});
        }
        assertTrue(LocalTrees.exists(file));
        assertThrows(FileAlreadyExistsException.class, () -> LocalTrees.create(file, false).close());
        try (var out = LocalTrees.create(file, true)) {
            out.write(new byte[]{3});
        }
        try (var in = LocalTrees.open(file)) {
            assertArrayEquals(new byte[]{3}, in.readAllBytes());
        }
        LocalTrees.deleteIfExists(file);
        assertFalse(LocalTrees.exists(file));
    }

    @Test
    public void folders_are_recognised_and_created() throws IOException {
        final var folder = tmp.resolve("one").resolve("two");
        assertFalse(LocalTrees.isFolder(folder));
        LocalTrees.createFolders(folder);
        assertTrue(LocalTrees.isFolder(folder));
        write(folder.resolve("f.txt"), "f");
        assertFalse(LocalTrees.isFolder(folder.resolve("f.txt")));
        assertEquals("f", Files.readString(folder.resolve("f.txt"), StandardCharsets.UTF_8));
    }

    @Test
    public void the_real_path_of_a_missing_path_keeps_its_missing_tail() throws IOException {
        Files.createDirectories(tmp.resolve("a"));
        final var real = tmp.toRealPath();
        assertEquals(real.resolve("a/b/c.txt"), LocalTrees.realPathOfNearestExisting(tmp.resolve("a/b/c.txt")));
        assertEquals(real.resolve("a"), LocalTrees.realPathOfNearestExisting(tmp.resolve("a/x/../.")));
        assertEquals(real, LocalTrees.realPathOfNearestExisting(tmp));
    }

    @Test
    public void the_real_path_follows_a_symlinked_folder() throws IOException {
        final var target = Files.createDirectories(tmp.resolve("target"));
        final Path link;
        try {
            link = Files.createSymbolicLink(tmp.resolve("link"), target);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "symbolic links are not available: " + e.getMessage());
            return;
        }
        assertEquals(target.toRealPath().resolve("f.txt"), LocalTrees.realPathOfNearestExisting(link.resolve("f.txt")));
    }
}
