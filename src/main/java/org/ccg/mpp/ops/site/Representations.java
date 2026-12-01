package org.ccg.mpp.ops.site;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.data.FileEntry;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.fs.ProjectFileStore;

public final class Representations {
    private static final String QUALITY = "q=";
    private static final String ANY = "*";
    private static final List<Encoding> PREFERRED = List.of(new Encoding("br", ".br"), new Encoding("gzip", ".gz"));

    private Representations() {
    }

    private record Encoding(String token, String suffix) {
    }

    public record Representation(ProjectFilePath path, FileEntry entry, String contentEncoding) {
    }

    public static Representation select(String acceptEncoding, ProjectFileStore store, String projectName,
            ProjectFilePath file, FileEntry entry) throws IOException {
        if (acceptEncoding != null && !file.isRoot()) {
            for (final var encoding : PREFERRED) {
                if (!accepts(acceptEncoding, encoding.token())) {
                    continue;
                }
                final var sibling = file.parent().child(file.name() + encoding.suffix());
                final var siblingEntry = store.stat(projectName, sibling);
                if (siblingEntry != null && !siblingEntry.isDirectory()) {
                    return new Representation(sibling, siblingEntry, encoding.token());
                }
            }
        }
        return new Representation(file, entry, null);
    }

    static boolean accepts(String acceptEncoding, String token) {
        for (final var item : acceptEncoding.split(",")) {
            final var parts = item.trim().split(";");
            final var name = parts[0].trim().toLowerCase(Locale.ROOT);
            if ((token.equals(name) || ANY.equals(name)) && quality(parts) > 0) {
                return true;
            }
        }
        return false;
    }

    private static double quality(String[] parts) {
        for (var i = 1; i < parts.length; i++) {
            final var parameter = parts[i].trim();
            if (parameter.startsWith(QUALITY)) {
                try {
                    return Double.parseDouble(parameter.substring(QUALITY.length()));
                } catch (NumberFormatException unparseable) {
                    return 0;
                }
            }
        }
        return 1;
    }
}
