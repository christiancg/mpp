package org.ccg.mpp.fs;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IdSet;

final class IndexRunMerge {
    private static final Comparator<FieldIndexEntry<String>> ORDER = FieldIndexLoader.orderFor(String.class);

    private IndexRunMerge() {
    }

    private static final class Cursor {
        private final BufferedReader reader;
        private final String projectName;
        private final String collName;
        private FieldIndexEntry<String> current;

        private Cursor(BufferedReader reader, String projectName, String collName) {
            this.reader = reader;
            this.projectName = projectName;
            this.collName = collName;
        }

        private boolean advance() throws IOException {
            String line;
            do {
                line = reader.readLine();
                if (line == null) {
                    current = null;
                    return false;
                }
            } while (line.isEmpty());
            current = FieldIndexEntry.fromIndexFileEntry(projectName, collName, line, String.class);
            return true;
        }

        private FieldIndexEntry<String> current() {
            return current;
        }

        private void close() throws IOException {
            reader.close();
        }
    }

    private record OpenRuns(List<Cursor> cursors) implements Closeable {
        private void add(Cursor cursor) {
            cursors.add(cursor);
        }

        @Override
        public void close() throws IOException {
            for (final var cursor : cursors) {
                cursor.close();
            }
        }
    }

    static void merge(List<Path> runs, String projectName, String collName, IndexLineWriter lines) throws IOException {
        try (var open = new OpenRuns(new ArrayList<>(runs.size()))) {
            final var queue = new PriorityQueue<Cursor>(
                    (left, right) -> ORDER.compare(left.current(), right.current()));
            for (final var run : runs) {
                final var cursor = new Cursor(Files.newBufferedReader(run, StandardCharsets.UTF_8), projectName,
                        collName);
                open.add(cursor);
                if (cursor.advance()) {
                    queue.add(cursor);
                }
            }
            while (!queue.isEmpty()) {
                final var first = queue.poll();
                final var word = first.current().getValue();
                final var ids = new IdSet();
                ids.addAll(first.current().getIds());
                requeue(first, queue);
                for (var same = queue.peek(); same != null
                        && word.equals(same.current().getValue()); same = queue.peek()) {
                    queue.remove();
                    ids.addAll(same.current().getIds());
                    requeue(same, queue);
                }
                lines.write(new FieldIndexEntry<>(projectName, collName, word, ids));
            }
        }
    }

    private static void requeue(Cursor cursor, PriorityQueue<Cursor> queue) throws IOException {
        if (cursor.advance()) {
            queue.add(cursor);
        }
    }
}
