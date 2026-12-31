package org.ccg.mpp.fs;

import java.io.IOException;

public final class IntentLogs {
    private IntentLogs() {
    }

    public static int openIntents(String dataPath, String projectName, String collName) throws IOException {
        return journal(dataPath).openIntents(projectName, collName).size();
    }

    public static int openIntentsUnder(String dataPath) throws IOException {
        final var journal = journal(dataPath);
        var open = 0;
        for (final var log : journal.findLogs()) {
            open += journal.openIntents(log).size();
        }
        return open;
    }

    private static WriteIntentJournal journal(String dataPath) {
        final var paths = new FilePaths();
        paths.useDataPath(dataPath);
        return new WriteIntentJournal(paths);
    }
}
