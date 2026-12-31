package org.ccg.mpp.unit.structure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

public final class ScannedFiles {
    private static final List<Path> ROOTS = Stream
            .of("src", "clients", "docs", "examples", "test_utils", "config", ".github").map(Path::of).toList();
    private static final List<String> TOP_LEVEL_FILES = List.of("README.md", "QUICKSTART.md", "CONTRIBUTING.md",
            "SECURITY.md", "Dockerfile", "docker-entrypoint.sh", "healthcheck.sh", "pom.xml", "mpp.cfg");
    private static final Set<String> BUILD_OUTPUT_FOLDERS = Set.of("target", "out", "node_modules", "bin", "obj",
            "dist", "coverage", "results", "artifacts", "__pycache__");

    private ScannedFiles() {
    }

    static List<Path> all() throws IOException {
        final var files = new ArrayList<Path>();
        TOP_LEVEL_FILES.stream().map(Path::of).filter(Files::isRegularFile).forEach(files::add);
        for (final var root : ROOTS) {
            if (Files.isDirectory(root)) {
                try (Stream<Path> paths = Files.walk(root)) {
                    paths.filter(Files::isRegularFile).filter(path -> scanned(relative(path))).forEach(files::add);
                }
            }
        }
        return files;
    }

    static boolean scanned(String relativePath) {
        final var segments = relativePath.split("/");
        for (var i = 0; i < segments.length - 1; i++) {
            final var folder = segments[i];
            if (BUILD_OUTPUT_FOLDERS.contains(folder) || i > 0 && folder.startsWith(".")) {
                return false;
            }
        }
        return !segments[segments.length - 1].startsWith(".");
    }

    static String relative(Path path) {
        return path.toString().replace('\\', '/');
    }
}
