package org.ccg.mpp.fs.io;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public final class LocalTrees {
    private static final String SEPARATOR = "/";

    private LocalTrees() {
    }

    public record Tree(List<String> folders, List<String> files) {
    }

    public static Tree walk(Path root) throws IOException {
        final var folders = new ArrayList<String>();
        final var files = new ArrayList<String>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (final var path : paths.toList()) {
                if (path.equals(root)) {
                    continue;
                }
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    folders.add(relative(root, path));
                } else if (Files.isRegularFile(path)) {
                    files.add(relative(root, path));
                }
            }
        }
        folders.sort(null);
        files.sort(null);
        return new Tree(List.copyOf(folders), List.copyOf(files));
    }

    private static String relative(Path root, Path path) {
        final var segments = new ArrayList<String>();
        for (final var segment : root.relativize(path)) {
            segments.add(segment.toString());
        }
        return String.join(SEPARATOR, segments);
    }

    public static Path resolve(Path root, String relative) {
        var resolved = root;
        for (final var segment : relative.split(SEPARATOR)) {
            if (!segment.isEmpty()) {
                resolved = resolved.resolve(segment);
            }
        }
        return resolved;
    }

    public static boolean isFolder(Path path) {
        return Files.isDirectory(path);
    }

    public static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    public static InputStream open(Path file) throws IOException {
        return Files.newInputStream(file);
    }

    public static OutputStream create(Path file, boolean replace) throws IOException {
        final var parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        return replace
                ? Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE)
                : Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public static void createFolders(Path folder) throws IOException {
        Files.createDirectories(folder);
    }

    public static void deleteIfExists(Path file) throws IOException {
        Files.deleteIfExists(file);
    }

    public static Path realPathOfNearestExisting(Path path) throws IOException {
        final var absolute = path.toAbsolutePath().normalize();
        var existing = absolute;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        return existing.toRealPath().resolve(existing.relativize(absolute));
    }
}
