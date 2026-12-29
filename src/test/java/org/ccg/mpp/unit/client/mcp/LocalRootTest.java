package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.mcp.LocalRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class LocalRootTest {
    @TempDir
    Path root;
    @TempDir
    Path elsewhere;

    private LocalRoot localRoot() {
        return LocalRoot.of(root.toString());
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
    public void test_relative_path_resolves_under_root() throws IOException {
        Files.createDirectories(root.resolve("site/css"));
        assertEquals(root.toRealPath().resolve("site/css"), localRoot().resolve("site/css"));
        assertEquals(root.toRealPath(), localRoot().resolve("."));
    }

    @Test
    public void test_dot_dot_escape_is_refused() {
        final var refusal = assertThrows(ClientException.class, () -> localRoot().resolve("../outside"));
        assertTrue(refusal.getMessage().contains("outside the local root"));
        assertEquals(ClientException.FAILED, refusal.exitCode());
    }

    @Test
    public void test_absolute_path_outside_is_refused() {
        assertThrows(ClientException.class, () -> localRoot().resolve(elsewhere.toString()));
    }

    @Test
    public void test_absolute_path_inside_is_allowed() throws IOException {
        assertEquals(root.toRealPath().resolve("a.txt"), localRoot().resolve(root.resolve("a.txt").toString()));
    }

    @Test
    public void test_symlink_escape_is_refused() throws IOException {
        assumeTrue(canSymlink(root));
        Files.createSymbolicLink(root.resolve("link"), elsewhere);
        assertThrows(ClientException.class, () -> localRoot().resolve("link/secret.txt"));
    }

    @Test
    public void test_missing_target_under_root_is_allowed() throws IOException {
        assertEquals(root.toRealPath().resolve("new/deep/file.txt"), localRoot().resolve("new/deep/file.txt"));
    }

    @Test
    public void test_relative_root_resolves_against_the_working_directory() throws IOException {
        Files.createDirectories(root.resolve("sites"));
        final var relative = LocalRoot.of("sites", root);
        assertEquals(root.toRealPath().resolve("sites"), relative.resolve("."));
    }

    @Test
    public void test_filesystem_root_default_refuses_local_tools() {
        final var filesystemRoot = Objects.requireNonNull(root.getRoot());
        final var defaulted = LocalRoot.of(null, filesystemRoot);
        final var refusal = assertThrows(ClientException.class, () -> defaulted.resolve("anything"));
        assertTrue(refusal.getMessage().contains("--local-root"));
        assertTrue(defaulted.describe().contains("filesystem root"));
    }

    @Test
    public void test_default_root_is_the_working_directory() throws IOException {
        assertEquals(root.toRealPath().toString(), LocalRoot.of(null, root).describe());
    }

    @Test
    public void test_missing_root_refuses_local_tools() {
        final var missing = LocalRoot.of(root.resolve("missing").toString());
        assertTrue(missing.describe().contains("is not a directory"));
        assertThrows(ClientException.class, () -> missing.resolve("x"));
    }

    @Test
    public void test_invalid_path_is_refused() {
        assertThrows(ClientException.class, () -> localRoot().resolve("bad\u0000name"));
    }
}
