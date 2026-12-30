package org.ccg.mpp.unit.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.Test;

public class FileSystemTrustedLiveRowsTest extends FileSystemTestBase {
    private static DbEntry document(String id, String value) {
        final var data = new JsonObject();
        data.addProperty(Globals.PK_FIELD, id);
        data.addProperty("v", value);
        return DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, data);
    }

    private void assertTrustedEqualsFolded(String after) throws IOException {
        final var trusted = fs.trustedLiveRows(TestGlobals.PROJECT, TestGlobals.COLL);
        assertTrue(trusted.isPresent(), "the live-row count is known after " + after);
        assertEquals(fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).size(), trusted.getAsLong(), after);
    }

    @Test
    public void test_a_missing_index_holds_no_rows() {
        fs.deleteCollectionFiles(TestGlobals.PROJECT, TestGlobals.COLL);
        assertEquals(0L, fs.trustedLiveRows(TestGlobals.PROJECT, TestGlobals.COLL).orElseThrow());
    }

    @Test
    public void test_the_live_row_count_follows_every_write_path() throws IOException {
        final var rows = new ArrayList<PkIndexEntry>();
        for (var i = 0; i < 3; i++) {
            rows.add(fs.insertIntoCollection(document("single-" + i, "a")));
        }
        assertTrustedEqualsFolded("inserts");

        final var updated = document("single-0", "b");
        rows.set(0, fs.updateFromCollection(updated, rows.getFirst()));
        assertTrustedEqualsFolded("an update");

        final var grown = document("single-1", "c".repeat(200));
        rows.set(1, fs.relocate(grown, rows.get(1), 1L, grown.encodeLine(), null, null));
        assertTrustedEqualsFolded("a relocation");

        fs.deleteFromCollection(rows.get(2));
        assertTrustedEqualsFolded("a delete");

        final var bulk = new ArrayList<DbEntry>();
        for (var i = 0; i < 5; i++) {
            bulk.add(document("bulk-" + i, "d"));
        }
        final var inserted = fs.bulkInsertIntoCollection(TestGlobals.PROJECT, TestGlobals.COLL, bulk);
        assertTrustedEqualsFolded("a bulk insert");

        inserted.forEach(entry -> entry.getData().addProperty("v", "e"));
        fs.bulkUpdateFromCollection(TestGlobals.PROJECT, TestGlobals.COLL, inserted.subList(0, 2));
        assertTrustedEqualsFolded("a bulk update");

        final var current = fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL);
        fs.writeBatch(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(document("batch-0", "f"), document("batch-1", "f")), DbEntry::getPage, DbEntry::encodeLine,
                List.of(current.getLast()));
        assertTrustedEqualsFolded("a batch of inserts and a delete");
    }

    @Test
    public void test_the_live_row_count_survives_compaction() throws IOException {
        var row = fs.insertIntoCollection(document("hot", "0"));
        fs.insertIntoCollection(document("cold", "0"));
        for (var i = 1; i <= Globals.PK_LOG_MIN_DEAD_ROWS + 10; i++) {
            row = fs.updateFromCollection(document("hot", Integer.toString(i)), row);
        }

        assertTrustedEqualsFolded("compactions");
    }

    @Test
    public void test_the_count_after_an_own_append_is_known_without_a_stat() throws IOException {
        fs.insertIntoCollection(document("a", "0"));
        fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL);
        fs.insertIntoCollection(document("b", "0"));
        Files.setLastModifiedTime(
                Path.of(TestGlobals.PATH, TestGlobals.PROJECT, TestGlobals.COLL, TestGlobals.COLL + "-pk.idx"),
                FileTime.fromMillis(0L));

        assertEquals(2L, fs.trustedLiveRows(TestGlobals.PROJECT, TestGlobals.COLL).orElseThrow(),
                "the store's own append is exact, so no attribute read can void it");
    }

    @Test
    public void test_the_live_row_count_follows_a_primary_key_rebuild() throws IOException {
        fs.insertIntoCollection(document("a", "0"));
        fs.insertIntoCollection(document("b", "0"));

        fs.applyPkIndexRebuild(TestGlobals.PROJECT, TestGlobals.COLL,
                fs.planPkIndexRebuild(TestGlobals.PROJECT, TestGlobals.COLL));
        assertTrustedEqualsFolded("a primary-key rebuild");

        fs.insertIntoCollection(document("c", "0"));
        assertTrustedEqualsFolded("an append after a primary-key rebuild");
    }
}
