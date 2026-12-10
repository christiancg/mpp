package org.ccg.mpp.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.ccg.mpp.fs.io.LocalTrees;

public final class MirrorLayout {
    public static final String FILES_FOLDER = "files";
    public static final String COLLECTIONS_FOLDER = "collections";
    public static final String DATA_FOLDER = "data";
    public static final String SCHEMA_NAME = "schema";
    private static final String SEPARATOR = "/";
    private static final String JSON = ".json";
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern FORBIDDEN_FILE_CHARACTERS = Pattern.compile("[\\\\:*?\"<>|%#]|[^ -~]");

    private record Placement(MirrorItem.Kind kind, String extension) {
    }

    private static final Map<String, Placement> NAMED_FOLDERS = Map.of("procedures",
            new Placement(MirrorItem.Kind.PROCEDURE, ".js"), "shared",
            new Placement(MirrorItem.Kind.SHARED_MODULE, ".js"), "entrypoints",
            new Placement(MirrorItem.Kind.ENTRYPOINT, JSON), "middlewares",
            new Placement(MirrorItem.Kind.MIDDLEWARE, JSON), "mounts", new Placement(MirrorItem.Kind.MOUNT, JSON),
            "schedules", new Placement(MirrorItem.Kind.SCHEDULE, JSON));

    public static final List<String> MIRRORED_FOLDERS = List.of("procedures", "shared", "entrypoints", "middlewares",
            "mounts", "schedules", COLLECTIONS_FOLDER, FILES_FOLDER, DATA_FOLDER);

    private MirrorLayout() {
    }

    public static boolean isName(String name) {
        return NAME.matcher(name).matches();
    }

    public static MirrorItem itemOf(String relativePath) {
        final var normalized = relativePath.replace('\\', '/');
        final var segments = normalized.split(SEPARATOR, -1);
        final var folder = segments[0];
        final var rest = Arrays.asList(segments).subList(1, segments.length);
        return switch (folder) {
            case FILES_FOLDER -> isFilePath(rest)
                    ? new MirrorItem(MirrorItem.Kind.FILE, SEPARATOR + String.join(SEPARATOR, rest), null, normalized)
                    : null;
            case COLLECTIONS_FOLDER -> collectionItem(rest, normalized);
            case DATA_FOLDER -> documentItem(rest, normalized);
            default -> namedItem(folder, rest, normalized);
        };
    }

    private static MirrorItem namedItem(String folder, List<String> rest, String normalized) {
        final var placement = NAMED_FOLDERS.get(folder);
        if (placement == null || rest.size() != 1) {
            return null;
        }
        final var name = withExtension(rest.getFirst(), placement.extension());
        return name == null ? null : new MirrorItem(placement.kind(), name, null, normalized);
    }

    private static boolean isFilePath(List<String> segments) {
        if (segments.isEmpty()) {
            return false;
        }
        for (final var segment : segments) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
                    || FORBIDDEN_FILE_CHARACTERS.matcher(segment).find()) {
                return false;
            }
        }
        return true;
    }

    private static String withExtension(String fileName, String extension) {
        if (!fileName.endsWith(extension)) {
            return null;
        }
        final var name = fileName.substring(0, fileName.length() - extension.length());
        return isName(name) ? name : null;
    }

    private static MirrorItem collectionItem(List<String> segments, String path) {
        if (segments.isEmpty() || segments.size() > 3 || !isName(segments.getFirst())) {
            return null;
        }
        final var collection = segments.getFirst();
        if (segments.size() == 2 && (SCHEMA_NAME + JSON).equals(segments.get(1))) {
            return new MirrorItem(MirrorItem.Kind.SCHEMA, SCHEMA_NAME, collection, path);
        }
        if (segments.size() == 3 && "triggers".equals(segments.get(1))) {
            final var name = withExtension(segments.get(2), JSON);
            return name == null ? null : new MirrorItem(MirrorItem.Kind.TRIGGER, name, collection, path);
        }
        return null;
    }

    private static MirrorItem documentItem(List<String> segments, String path) {
        if (segments.size() != 2 || !isName(segments.getFirst())) {
            return null;
        }
        final var name = withExtension(segments.get(1), JSON);
        return name == null ? null : new MirrorItem(MirrorItem.Kind.DOCUMENT, name, segments.getFirst(), path);
    }

    public static List<MirrorItem> scan(Path root) throws IOException {
        final var items = new ArrayList<MirrorItem>();
        for (final var folder : MIRRORED_FOLDERS) {
            final var path = root.resolve(folder);
            if (!LocalTrees.isFolder(path)) {
                continue;
            }
            for (final var relative : LocalTrees.walk(path).files()) {
                final var item = itemOf(folder + SEPARATOR + relative);
                if (item != null) {
                    items.add(item);
                }
            }
        }
        items.sort(Comparator.comparing(MirrorItem::relativePath));
        return List.copyOf(items);
    }
}
