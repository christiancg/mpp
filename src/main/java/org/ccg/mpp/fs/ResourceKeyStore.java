package org.ccg.mpp.fs;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.ccg.mpp.fs.io.OwnerOnlyFiles;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;
import org.ccg.mpp.fs.io.ResourceKeyFile;

public final class ResourceKeyStore {
    private static final String TEMP_SUFFIX = ".tmp";

    private ResourceKeyStore() {
    }

    public static boolean exists(Path keyFile) {
        return ResourceKeyFile.exists(keyFile);
    }

    public static String read(Path keyFile) throws IOException {
        return ResourceKeyFile.read(keyFile);
    }

    public static Creation create(Path keyFile, String content) throws IOException {
        return create(keyFile, content, OwnerOnlyFiles.supported());
    }

    static Creation create(Path keyFile, String content, boolean posix) throws IOException {
        final var target = keyFile.toAbsolutePath();
        final var folder = target.getParent();
        if (folder == null) {
            throw new IOException("the resource key path " + target + " names no file inside a directory");
        }
        final var folderCreation = createFolder(folder, posix);
        if (ResourceKeyFile.exists(target)) {
            return Creation.ALREADY_EXISTED;
        }
        final var temp = target.resolveSibling(target.getFileName() + TEMP_SUFFIX);
        ResourceKeyFile.delete(temp);
        final var fileCreation = ResourceKeyFile.writeNew(temp, content, posix);
        try {
            SyncedWrites.content(temp);
        } catch (IOException failed) {
            throw removed(temp, "could not be forced to the device", failed);
        }
        if (!ResourceKeyFile.moveIfAbsent(temp, target)) {
            ResourceKeyFile.delete(temp);
            return Creation.ALREADY_EXISTED;
        }
        try {
            SyncedWrites.entries(folder);
        } catch (IOException failed) {
            throw removed(target, "was written, but its directory could not be synced to the device", failed);
        }
        return folderCreation == Creation.DEFAULT_PERMISSIONS ? folderCreation : fileCreation;
    }

    private static Creation createFolder(Path folder, boolean posix) throws IOException {
        final var missing = OwnerOnly.missingLevels(folder);
        final var creation = ResourceKeyFile.createFolder(folder, posix);
        try {
            for (final var level : missing) {
                SyncedWrites.entries(level.getParent());
            }
        } catch (IOException failed) {
            throw removedFolders(missing, failed);
        }
        return creation;
    }

    private static IOException removedFolders(List<Path> created, IOException failed) {
        final var reported = new IOException("the directory " + created.getLast() + " of the resource key could not be"
                + " synced to the device, so it was removed and is created again at the next start: "
                + failed.getMessage(), failed);
        for (final var level : created.reversed()) {
            try {
                ResourceKeyFile.delete(level);
            } catch (IOException undeleted) {
                reported.addSuppressed(undeleted);
            }
        }
        return reported;
    }

    private static IOException removed(Path file, String what, IOException failed) {
        final var reported = new IOException("the new resource key " + file + " " + what + ", so it was removed and"
                + " a new one is generated at the next start: " + failed.getMessage(), failed);
        try {
            ResourceKeyFile.delete(file);
        } catch (IOException undeleted) {
            reported.addSuppressed(undeleted);
        }
        return reported;
    }
}
