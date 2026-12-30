package org.ccg.mpp.fs;

import java.io.IOException;
import java.util.List;

public final class StaleWriteIntent {
    private StaleWriteIntent() {
    }

    public static String writeVacuumIntent(String dataPath, String projectName, String collName, long page)
            throws IOException {
        final var paths = new FilePaths();
        paths.useDataPath(dataPath);
        return new WriteIntentJournal(paths).begin(projectName, collName, List.of(new WriteIntent.Vacuum(page)))
                .label();
    }
}
