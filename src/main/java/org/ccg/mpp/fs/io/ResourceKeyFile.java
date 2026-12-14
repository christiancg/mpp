package org.ccg.mpp.fs.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;

public final class ResourceKeyFile {
    private ResourceKeyFile() {
    }

    public static boolean exists(Path keyFile) {
        return Files.exists(keyFile);
    }

    public static String read(Path keyFile) throws IOException {
        return Files.readString(keyFile, StandardCharsets.UTF_8);
    }

    public static Creation createFolder(Path folder, boolean posix) throws IOException {
        return OwnerOnlyFiles.createDirectories(folder, posix);
    }

    public static Creation writeNew(Path file, String content, boolean posix) throws IOException {
        final var creation = OwnerOnlyFiles.ensureOwnerOnlyFile(file, posix);
        if (creation == Creation.ALREADY_EXISTED) {
            throw new FileAlreadyExistsException(file.toString());
        }
        try (var out = Files.newOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return creation;
    }

    public static boolean moveIfAbsent(Path from, Path to) throws IOException {
        try {
            Files.move(from, to);
            return true;
        } catch (FileAlreadyExistsException present) {
            return false;
        }
    }

    public static void delete(Path file) throws IOException {
        Files.deleteIfExists(file);
    }
}
