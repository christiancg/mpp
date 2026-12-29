package io.github.christiancg.mpp.client.files;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

record LocalTree(SortedSet<String> folders, SortedMap<String, Path> files) {
    LocalTree {
        folders = Collections.unmodifiableSortedSet(folders);
        files = Collections.unmodifiableSortedMap(files);
    }

    static LocalTree of(Path local) throws IOException {
        if (!Files.isDirectory(local)) {
            throw new IllegalArgumentException(
                    "an upload of a directory needs an existing local directory, not " + local);
        }
        final var root = local.toRealPath();
        final var folders = new TreeSet<String>();
        final var files = new TreeMap<String, Path>();
        for (final var path : pathsUnder(root)) {
            if (path.equals(root)) {
                continue;
            }
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                folders.add(relativeOf(root, path));
            } else if (Files.isRegularFile(path)) {
                files.put(relativeOf(root, path), path);
            }
        }
        return new LocalTree(folders, files);
    }

    private static List<Path> pathsUnder(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.toList();
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    boolean holds(String relative) {
        return files.containsKey(relative) || folders.contains(relative);
    }

    private static String relativeOf(Path root, Path path) {
        final var relative = new StringJoiner("/");
        for (final var name : root.relativize(path)) {
            relative.add(name.toString());
        }
        return relative.toString();
    }
}
