package org.ccg.mpp.unit.fs;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.IndexedDbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

public abstract class FileSystemTestBase {
    protected FileSystem fs;

    @BeforeEach
    public void setUpFileSystem() throws Exception {
        TestUtils.setPrivateField(Configuration.getInstance(), "dataPath", TestGlobals.PATH);
        fs = freshFs();
    }

    @AfterEach
    public void tearDownFileSystem() {
        final var dbDir = new File(TestGlobals.PATH);
        if (dbDir.exists() && dbDir.isDirectory() && dbDir.canRead() && dbDir.canWrite()
                && Objects.requireNonNull(dbDir.listFiles()).length > 0) {
            TestUtils.deleteFolder(dbDir);
        }
    }

    static FileSystem freshFs() throws NoSuchFieldException, IllegalAccessException, IOException {
        FileSystem fs = new FileSystem();
        TestUtils.setDataPath(fs, TestGlobals.PATH);
        fs.createDataFolder();
        fs.createAdminProject();
        fs.createProjectFolder(TestGlobals.PROJECT);
        fs.createCollectionFile(TestGlobals.PROJECT, TestGlobals.COLL);
        return fs;
    }

    static PkIndexEntry insertOnPage(FileSystem fs, String id, long page) throws IOException {
        JsonObject data = new JsonObject();
        data.addProperty(Globals.PK_FIELD, id);
        data.addProperty("v", "short");
        DbEntry e = new DbEntry();
        e.setProjectName(TestGlobals.PROJECT);
        e.setCollectionName(TestGlobals.COLL);
        e.set_id(id);
        e.setData(data);
        e.setPage(page);
        return fs.insertIntoCollection(e);
    }

    static IndexedDbEntry updateEntry(PkIndexEntry idx, String id, String newValue) {
        JsonObject data = new JsonObject();
        data.addProperty(Globals.PK_FIELD, id);
        data.addProperty("v", newValue);
        IndexedDbEntry u = new IndexedDbEntry();
        u.setIndex(idx);
        u.setProjectName(TestGlobals.PROJECT);
        u.setCollectionName(TestGlobals.COLL);
        u.set_id(id);
        u.setData(data);
        return u;
    }

    static String readValueFromDisk(FileSystem fs, String id) throws Exception {
        final var disk = fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL);
        final var pk = disk.stream().filter(p -> p.getValue().equals(id)).findFirst().orElseThrow();
        assertTrue(pk.getPosition() >= 0, "primary-key index position for '" + id + "' must not be negative");
        return fs.getById(pk).getData().get("v").asJsonString().getValue();
    }
}
