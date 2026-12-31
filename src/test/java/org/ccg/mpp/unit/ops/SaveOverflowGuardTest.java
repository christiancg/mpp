package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.IntentLogs;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SaveOverflowGuardTest {
    private static final long MAX_PAGE_BYTES = 4096L;
    private static final long MAX_DOCUMENT_BYTES = 1024L;
    private static final int DOCUMENTS = 20;
    private static final int SEEDED = 10;
    private static final int SEED_PAYLOAD = 250;
    private static final int GROWTH = 100;
    private static final int INSERT_PAYLOAD = 600;
    private static final String INSERTED_ID = "fresh";
    private static final int RELOCATION_DOCUMENTS = 5;
    private static final int SMALL = 600;
    private static final int GROWN = 1600;
    private static final String RELOCATED = "r2";
    private static final Configuration configuration = Configuration.getInstance();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Cache cache = IocContainer.get(Cache.class);

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "maxPageBytes", MAX_PAGE_BYTES);
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", MAX_DOCUMENT_BYTES);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "maxPageBytes", 2_097_152L);
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", 1_048_576L);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static JsonObject document(String id, int payloadLength) {
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("payload", new JsonString("x".repeat(payloadLength)));
        return object;
    }

    private OperationStatus saveStatus(String id, int payloadLength) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id, payloadLength));
        request.set_id(id);
        return processor.processMessage(request).getStatus();
    }

    private void save(String id, int payloadLength) {
        assertEquals(OperationStatus.OK, saveStatus(id, payloadLength));
    }

    private static File collectionFolder() {
        return new File(TestGlobals.PATH + Globals.FILE_SEPARATOR + TestGlobals.PROJECT + Globals.FILE_SEPARATOR
                + TestGlobals.COLL);
    }

    private List<Long> pageFileSizes() throws Exception {
        final var files = collectionFolder().listFiles((_, name) -> name.endsWith(Globals.PAGE_FILE_EXTENSION));
        final var sizes = new ArrayList<Long>();
        if (files != null) {
            for (final var file : files) {
                sizes.add(Files.size(file.toPath()));
            }
        }
        return sizes;
    }

    private boolean isReadable(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        return processor.processMessage(request) instanceof FindByIdResponse;
    }

    @Test
    public void test_back_to_back_in_place_growths_relocate_without_waiting_for_the_indexer() throws Exception {
        for (var i = 0; i < DOCUMENTS; i++) {
            save("g" + i, 20);
        }

        for (var i = 0; i < DOCUMENTS; i++) {
            save("g" + i, 700);
        }

        for (final var size : pageFileSizes()) {
            assertTrue(size <= MAX_PAGE_BYTES,
                    "a page grew to " + size + " bytes, past maxPageBytes " + MAX_PAGE_BYTES);
        }
        for (var i = 0; i < DOCUMENTS; i++) {
            assertTrue(isReadable("g" + i), "g" + i + " must survive the relocation");
        }
    }

    @Test
    public void test_the_page_entry_count_is_unchanged_by_an_in_place_update() {
        save("u1", 20);
        final var countAfterInsert = entryCountOfFirstPage();
        final var sizeAfterInsert = sizeOfFirstPage();

        save("u1", 120);

        assertEquals(countAfterInsert, entryCountOfFirstPage(), "an in-place update must not change the row count");
        assertTrue(sizeOfFirstPage() > sizeAfterInsert, "an in-place update must move the recorded page size");
    }

    @Test
    public void test_a_shrinking_update_lowers_the_recorded_page_size() {
        save("s1", 400);
        final var sizeAfterInsert = sizeOfFirstPage();

        save("s1", 20);

        assertTrue(sizeOfFirstPage() < sizeAfterInsert, "a shrinking update must lower the recorded page size");
        assertEquals(1, entryCountOfFirstPage());
    }

    @Test
    public void test_a_bulk_update_still_stays_in_place() throws Exception {
        final var small = new ArrayList<JsonObject>();
        for (var i = 0; i < DOCUMENTS; i++) {
            small.add(document("b" + i, 20));
        }
        bulkSave(small);

        final var grown = new ArrayList<JsonObject>();
        for (var i = 0; i < DOCUMENTS; i++) {
            grown.add(document("b" + i, 700));
        }
        bulkSave(grown);

        assertTrue(pageFileSizes().stream().anyMatch(size -> size > MAX_PAGE_BYTES),
                "a bulk update is documented to stay in place, so it may still overrun a page");
    }

    private void bulkSave(List<JsonObject> objects) {
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(objects);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private long sizeOfFirstPage() {
        return cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream().filter(e -> e.getPage() == 0L)
                .mapToLong(AdminPageEntry::getSizeBytes).findFirst().orElse(0L);
    }

    private int entryCountOfFirstPage() {
        return cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream().filter(e -> e.getPage() == 0L)
                .mapToInt(AdminPageEntry::getDocumentCount).findFirst().orElse(0);
    }

    private static String seededId(int index) {
        return "seed" + index;
    }

    private void seedOnePage() {
        for (var i = 0; i < SEEDED; i++) {
            save(seededId(i), SEED_PAYLOAD);
        }
    }

    private List<JsonObject> resizedSeeds(int payloadLength) {
        final var objects = new ArrayList<JsonObject>();
        for (var i = 0; i < SEEDED; i++) {
            objects.add(document(seededId(i), payloadLength));
        }
        return objects;
    }

    private long pageOf(String id) throws Exception {
        final var primaryKeyIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        final var position = Collections.binarySearch(primaryKeyIndex, id);
        assertTrue(position >= 0, id + " is not in the primary-key index");
        return primaryKeyIndex.get(position).getPage();
    }

    private long inMemorySizeOfPageZero() {
        return cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream().filter(p -> p.getPage() == 0)
                .mapToLong(AdminPageEntry::getSizeBytes).sum();
    }

    private static long liveBytesOfPageZero() throws Exception {
        return IocContainer.get(FileSystem.class).readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(row -> row.getPage() == 0L).mapToLong(PkIndexEntry::getLength).sum();
    }

    @Test
    public void test_a_bulk_update_applies_its_size_delta_before_the_insert_half_places_documents() throws Exception {
        seedOnePage();
        assertEquals(0L, pageOf(seededId(0)), "the fixture must seed one page");
        final var objects = resizedSeeds(SEED_PAYLOAD + GROWTH);
        objects.add(document(INSERTED_ID, INSERT_PAYLOAD));

        bulkSave(objects);

        assertNotEquals(0L, pageOf(INSERTED_ID), "the insert was placed against the page's pre-growth size");
    }

    @Test
    public void test_the_next_save_sees_the_grown_page() throws Exception {
        seedOnePage();
        bulkSave(resizedSeeds(SEED_PAYLOAD + GROWTH));

        save(INSERTED_ID, INSERT_PAYLOAD);

        assertNotEquals(0L, pageOf(INSERTED_ID));
    }

    @Test
    public void test_a_bulk_update_moves_the_in_memory_size_with_the_file() throws Exception {
        seedOnePage();
        bulkSave(resizedSeeds(SEED_PAYLOAD + GROWTH));
        assertEquals(liveBytesOfPageZero(), inMemorySizeOfPageZero(), "after a growth");

        bulkSave(resizedSeeds(1));
        assertEquals(liveBytesOfPageZero(), inMemorySizeOfPageZero(), "after a shrink");
    }

    @Test
    public void test_the_bulk_updated_event_does_not_apply_the_delta_a_second_time() throws Exception {
        seedOnePage();
        bulkSave(resizedSeeds(SEED_PAYLOAD + GROWTH));
        final var sizeAfterTheWrite = inMemorySizeOfPageZero();
        final var updated = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL,
                document(seededId(0), SEED_PAYLOAD + GROWTH));
        updated.setPage(0);
        updated.setPreviousByteSize(updated.byteSize() - GROWTH);

        AdminOperationHelper.bulkUpdateEntryCount(TestGlobals.PROJECT, TestGlobals.COLL, EventType.UPDATED,
                List.of(DocumentRef.of(updated)), 0L);

        assertEquals(sizeAfterTheWrite, inMemorySizeOfPageZero());
    }

    private void seedRelocationPages() throws Exception {
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", 1_048_576L);
        for (var i = 0; i < RELOCATION_DOCUMENTS; i++) {
            save("r" + i, SMALL);
        }
    }

    private int payloadLengthOfTheRelocatedDocument() {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(RELOCATED);
        final var response = processor.processMessage(request);
        assertInstanceOf(FindByIdResponse.class, response, RELOCATED + " must stay reachable by id");
        return ((FindByIdResponse) response).getDocument().get("payload").asJsonString().getValue().length();
    }

    private static int openIntents() throws IOException {
        return IntentLogs.openIntents(new File(TestGlobals.PATH).getAbsolutePath(), TestGlobals.PROJECT,
                TestGlobals.COLL);
    }

    @Test
    public void aSuccessfulRelocationLeavesNoMarker() throws Exception {
        seedRelocationPages();

        assertEquals(OperationStatus.OK, saveStatus(RELOCATED, GROWN));

        assertEquals(GROWN, payloadLengthOfTheRelocatedDocument());
        assertEquals(0, openIntents());
    }

    @Test
    public void aFailedInsertRestoresTheOldCopyAndEndsTheMarker() throws Exception {
        seedRelocationPages();
        final var blockedPage = new File(collectionFolder(),
                TestGlobals.COLL + Globals.FILE_PAGE_SEPARATOR + "1" + Globals.PAGE_FILE_EXTENSION);
        assertTrue(blockedPage.mkdir());
        try {
            assertNotEquals(OperationStatus.OK, saveStatus(RELOCATED, GROWN));

            assertEquals(SMALL, payloadLengthOfTheRelocatedDocument());
            assertEquals(0, openIntents());
        } finally {
            assertTrue(blockedPage.delete());
        }
    }
}
