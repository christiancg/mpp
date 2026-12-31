package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.bckg_ops.BackgroundLanes;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CreateCollectionRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.DropCollectionRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.DeleteResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class OperationProcessorWriteTest {
    final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    @BeforeAll
    static void setUpBeforeClass() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    public static void tearDownAll() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @Test
    public void test_delete_operation_success() {
        SaveRequest saveRequest = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        var obj = new JsonObject();
        obj.add("_id", new JsonString("123"));
        saveRequest.setDocument(obj);
        final var saveResponse = processor.processMessage(saveRequest);
        assertNotNull(saveResponse);
        assertEquals(OperationStatus.OK, saveResponse.getStatus());

        DeleteRequest request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("123");
        DeleteResponse response = (DeleteResponse) processor.processMessage(request);

        assertEquals(OperationStatus.OK, response.getStatus());
    }

    @Test
    public void test_bulk_save() {
        BulkSaveRequest request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        List<JsonObject> objects = new ArrayList<>();

        JsonObject obj1 = new JsonObject();
        obj1.add(Globals.PK_FIELD, "id1");
        JsonObject obj2 = new JsonObject();
        obj2.add(Globals.PK_FIELD, "id2");

        objects.add(obj1);
        objects.add(obj2);
        request.setDocuments(objects);

        BulkSaveResponse response = (BulkSaveResponse) processor.processMessage(request);

        assertNotNull(response);
        assertEquals(OperationStatus.OK, response.getStatus());
        assertEquals(2, response.getInsertedIds().size());
        assertTrue(response.getUpdatedIds().isEmpty());
    }

    @Test
    public void test_save_operation_assigns_page() throws Exception {
        SaveRequest saveRequest = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, "testPageAssignedId");
        saveRequest.setDocument(obj);

        SaveResponse response = (SaveResponse) processor.processMessage(saveRequest);
        assertEquals(OperationStatus.OK, response.getStatus());

        final var cache = IocContainer.get(org.ccg.mpp.cache.Cache.class);
        final var pkIdx = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        final var saved = pkIdx.stream().filter(p -> p.getValue().equals("testPageAssignedId")).findFirst();
        assertTrue(saved.isPresent());
        assertEquals(0L, saved.get().getPage());
    }

    @Test
    public void test_save_operation_updates_existing_entry() {
        SaveRequest firstSave = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("updateMe"));
        obj.add("value", new JsonNumber(1));
        firstSave.setDocument(obj);
        firstSave.set_id("updateMe");
        SaveResponse firstResponse = (SaveResponse) processor.processMessage(firstSave);
        assertEquals(OperationStatus.OK, firstResponse.getStatus());

        SaveRequest secondSave = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject updated = new JsonObject();
        updated.add(Globals.PK_FIELD, new JsonString("updateMe"));
        updated.add("value", new JsonNumber(2));
        secondSave.setDocument(updated);
        secondSave.set_id("updateMe");
        SaveResponse secondResponse = (SaveResponse) processor.processMessage(secondSave);

        assertEquals(OperationStatus.OK, secondResponse.getStatus());
        assertEquals("updateMe", secondResponse.get_id());
    }

    @Test
    public void test_delete_returns_not_found_for_missing_entry() {
        DeleteRequest request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("no-such-id");

        OperationResponse response = processor.processMessage(request);

        assertEquals(OperationStatus.NOT_FOUND, response.getStatus());
        assertEquals("404-2", response.getErrorCode());
    }

    @Test
    public void test_bulk_save_updates_existing_entries() {
        SaveRequest insert = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("bulkExisting"));
        obj.add("v", new JsonNumber(1));
        insert.setDocument(obj);
        insert.set_id("bulkExisting");
        processor.processMessage(insert);

        BulkSaveRequest bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject updated = new JsonObject();
        updated.add(Globals.PK_FIELD, new JsonString("bulkExisting"));
        updated.add("v", new JsonNumber(2));
        JsonObject newOne = new JsonObject();
        newOne.add(Globals.PK_FIELD, new JsonString("bulkNew"));
        bulk.setDocuments(List.of(updated, newOne));

        BulkSaveResponse response = (BulkSaveResponse) processor.processMessage(bulk);

        assertEquals(OperationStatus.OK, response.getStatus());
        assertTrue(response.getInsertedIds().contains("bulkNew"));
    }

    @Test
    public void test_save_oversized_entry_returns_error() {
        SaveRequest request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("bigId"));
        obj.add("bigField", new JsonString("x".repeat(1_048_600)));
        request.setDocument(obj);

        OperationResponse response = processor.processMessage(request);

        assertEquals(OperationStatus.ERROR, response.getStatus());
        assertEquals("400-2", response.getErrorCode());
    }

    @Test
    public void test_bulk_save_duplicate_id_returns_error() {
        BulkSaveRequest request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj1 = new JsonObject();
        obj1.add(Globals.PK_FIELD, new JsonString("dupId"));
        JsonObject obj2 = new JsonObject();
        obj2.add(Globals.PK_FIELD, new JsonString("dupId"));
        request.setDocuments(List.of(obj1, obj2));

        OperationResponse response = processor.processMessage(request);

        assertEquals(OperationStatus.ERROR, response.getStatus());
        assertEquals("400-3", response.getErrorCode());
        assertTrue(response.getMessage().contains("dupId"));
    }

    @Test
    public void test_bulk_save_oversized_entry_returns_error() {
        BulkSaveRequest request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        JsonObject obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("bigId2"));
        obj.add("bigField", new JsonString("x".repeat(1_048_600)));
        request.setDocuments(List.of(obj));

        OperationResponse response = processor.processMessage(request);

        assertEquals(OperationStatus.ERROR, response.getStatus());
        assertEquals("400-2", response.getErrorCode());
    }

    @Test
    public void test_save_records_collection_usage() {
        final var mm = IocContainer.get(org.ccg.mpp.cache.MemoryManagement.class);
        final var before = mm.getCounter(org.ccg.mpp.cache.AccessKind.COLLECTION, TestGlobals.PROJECT, TestGlobals.COLL,
                null);
        final var beforeCount = before == null ? 0L : before.getAccessCount();
        SaveRequest saveRequest = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("usage-id-1"));
        saveRequest.setDocument(obj);
        processor.processMessage(saveRequest);
        final var after = mm.getCounter(org.ccg.mpp.cache.AccessKind.COLLECTION, TestGlobals.PROJECT, TestGlobals.COLL,
                null);
        assertNotNull(after);
        assertTrue(after.getAccessCount() > beforeCount);
    }

    @Test
    public void test_save_admin_collection_does_not_record_usage() {
        final var mm = IocContainer.get(org.ccg.mpp.cache.MemoryManagement.class);
        mm.recordAccess(org.ccg.mpp.cache.AccessKind.COLLECTION, Globals.ADMIN_PROJECT_NAME, "projects", null);
        assertNull(
                mm.getCounter(org.ccg.mpp.cache.AccessKind.COLLECTION, Globals.ADMIN_PROJECT_NAME, "projects", null));
    }

    @Test
    public void test_save_grow_update_relocates_to_avoid_page_overflow() throws Exception {
        final var cache = IocContainer.get(org.ccg.mpp.cache.Cache.class);
        final var config = org.ccg.mpp.config.Configuration.getInstance();
        final var originalMaxPage = config.getMaxPageBytes();
        final var originalMaxEntry = config.getMaxDocumentBytes();
        final var collName = "overflowColl";
        TestUtils.setPrivateField(config, "maxPageBytes", 2000L);
        TestUtils.setPrivateField(config, "maxDocumentBytes", 100_000L);
        try {
            processor.processMessage(new CreateCollectionRequest(TestGlobals.PROJECT, collName));

            // "keep" (~300 B) plus a small "a", co-located on page 0. Sized so that growing "a" to ~1.8 KB
            // makes page 0 overflow maxPageBytes (keepBytes + newBytes > 2000) yet the grown "a" still fits
            // on a fresh page (newBytes < 2000), forcing a relocation rather than an in-place rewrite.
            final var keepSave = new SaveRequest(TestGlobals.PROJECT, collName);
            final var keepObj = new JsonObject();
            keepObj.add(Globals.PK_FIELD, new JsonString("keep"));
            keepObj.add("v", new JsonString("k".repeat(280)));
            keepSave.setDocument(keepObj);
            keepSave.set_id("keep");
            assertEquals(OperationStatus.OK, processor.processMessage(keepSave).getStatus());

            final var aSave = new SaveRequest(TestGlobals.PROJECT, collName);
            final var aObj = new JsonObject();
            aObj.add(Globals.PK_FIELD, new JsonString("a"));
            aObj.add("v", new JsonString("small"));
            aSave.setDocument(aObj);
            aSave.set_id("a");
            assertEquals(OperationStatus.OK, processor.processMessage(aSave).getStatus());

            final var pkIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, collName);
            final var keepPageBefore = pkIndex.stream().filter(p -> p.getValue().equals("keep")).findFirst()
                    .orElseThrow().getPage();
            final var aPageBefore = pkIndex.stream().filter(p -> p.getValue().equals("a")).findFirst().orElseThrow()
                    .getPage();
            assertEquals(0L, keepPageBefore);
            assertEquals(0L, aPageBefore, "both docs must start co-located on page 0");

            final var bigValue = "x".repeat(1780);
            final var growSave = new SaveRequest(TestGlobals.PROJECT, collName);
            final var grown = new JsonObject();
            grown.add(Globals.PK_FIELD, new JsonString("a"));
            grown.add("v", new JsonString(bigValue));
            growSave.setDocument(grown);
            growSave.set_id("a");
            assertEquals(OperationStatus.OK, processor.processMessage(growSave).getStatus());

            final var pkAfter = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, collName);
            final var aPageAfter = pkAfter.stream().filter(p -> p.getValue().equals("a")).findFirst().orElseThrow()
                    .getPage();
            final var keepPageAfter = pkAfter.stream().filter(p -> p.getValue().equals("keep")).findFirst()
                    .orElseThrow().getPage();
            assertEquals(0L, keepPageAfter, "the untouched doc must stay on page 0");
            assertTrue(aPageAfter > 0L, "the grown doc must relocate off page 0 (was " + aPageAfter + ")");

            final var find = new FindByIdRequest(TestGlobals.PROJECT, collName);
            find.set_id("a");
            final var found = (FindByIdResponse) processor.processMessage(find);
            assertEquals(OperationStatus.OK, found.getStatus());
            assertEquals(bigValue, found.getDocument().get("v").asJsonString().getValue());

            final var collFolder = new java.io.File(TestGlobals.PATH + Globals.FILE_SEPARATOR + TestGlobals.PROJECT
                    + Globals.FILE_SEPARATOR + collName);
            final var datFiles = collFolder.listFiles((_, n) -> n.endsWith(Globals.PAGE_FILE_EXTENSION));
            assertNotNull(datFiles);
            for (final var dat : datFiles) {
                assertTrue(dat.length() <= 2000L,
                        "page file " + dat.getName() + " (" + dat.length() + " bytes) must not exceed maxPageBytes");
            }
        } finally {
            TestUtils.setPrivateField(config, "maxPageBytes", originalMaxPage);
            TestUtils.setPrivateField(config, "maxDocumentBytes", originalMaxEntry);
            processor.processMessage(new DropCollectionRequest(TestGlobals.PROJECT, collName));
        }
    }

    @Test
    public void test_save_grow_update_without_page_metadata_updates_in_place() {
        final var cache = IocContainer.get(org.ccg.mpp.cache.Cache.class);
        final var collName = "noPageMetaColl";
        processor.processMessage(new CreateCollectionRequest(TestGlobals.PROJECT, collName));
        try {
            final var save = new SaveRequest(TestGlobals.PROJECT, collName);
            final var o = new JsonObject();
            o.add(Globals.PK_FIELD, new JsonString("x"));
            o.add("v", new JsonString("one"));
            save.setDocument(o);
            save.set_id("x");
            assertEquals(OperationStatus.OK, processor.processMessage(save).getStatus());

            // Drop the in-memory page metadata so wouldOverflowPage hits its null fallback.
            cache.removeAdminPageEntries(TestGlobals.PROJECT, collName);

            final var upd = new SaveRequest(TestGlobals.PROJECT, collName);
            final var o2 = new JsonObject();
            o2.add(Globals.PK_FIELD, new JsonString("x"));
            o2.add("v", new JsonString("two"));
            upd.setDocument(o2);
            upd.set_id("x");
            assertEquals(OperationStatus.OK, processor.processMessage(upd).getStatus());

            final var find = new FindByIdRequest(TestGlobals.PROJECT, collName);
            find.set_id("x");
            final var found = (FindByIdResponse) processor.processMessage(find);
            assertEquals(OperationStatus.OK, found.getStatus());
            assertEquals("two", found.getDocument().get("v").asJsonString().getValue());
        } finally {
            processor.processMessage(new DropCollectionRequest(TestGlobals.PROJECT, collName));
        }
    }

    // A single-document insert calls updatePageSizeInMemory synchronously; the subsequent background
    // CREATED event must only persist — entryCount and pageSize must both remain at 1x, not 2x.
    @Test
    public void test_single_save_insert_page_entry_count_single_counted() throws Exception {
        final var cache = IocContainer.get(Cache.class);

        final var obj = new JsonObject();
        obj.add(Globals.PK_FIELD, new JsonString("singleSaveId1"));
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        save.setDocument(obj);
        save.set_id("singleSaveId1");

        assertEquals(OperationStatus.OK, processor.processMessage(save).getStatus());

        final var pageEntries = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);
        assertNotNull(pageEntries);
        final var page0Before = pageEntries.stream().filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0Before.isPresent());
        final long countBefore = page0Before.get().getDocumentCount();
        final long sizeBefore = page0Before.get().getSizeBytes();

        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj);
        entry.set_id("singleSaveId1");
        entry.setPage(0L);
        AdminOperationHelper.bulkUpdateEntryCount(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                DocumentRef.allOf(List.of(entry)), 0L);

        final var page0After = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0After.isPresent());
        assertEquals(countBefore, page0After.get().getDocumentCount(), "entryCount must not be incremented again");
        assertEquals(sizeBefore, page0After.get().getSizeBytes(), "pageSize must not be incremented again");
    }

    @Test
    public void test_bulk_save_insert_page_entry_count_single_counted() throws Exception {
        final var cache = IocContainer.get(Cache.class);

        final var obj1 = new JsonObject();
        obj1.add(Globals.PK_FIELD, new JsonString("bulkSaveId1"));
        final var obj2 = new JsonObject();
        obj2.add(Globals.PK_FIELD, new JsonString("bulkSaveId2"));

        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(List.of(obj1, obj2));
        assertEquals(OperationStatus.OK, processor.processMessage(bulk).getStatus());

        final var pageEntries = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);
        assertNotNull(pageEntries);
        final var page0Before = pageEntries.stream().filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0Before.isPresent());
        final long countBefore = page0Before.get().getDocumentCount();
        final long sizeBefore = page0Before.get().getSizeBytes();

        final var e1 = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj1);
        e1.setPage(0L);
        final var e2 = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, obj2);
        e2.setPage(0L);
        AdminOperationHelper.bulkUpdateEntryCount(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                DocumentRef.allOf(List.of(e1, e2)), 0L);

        final var page0After = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0After.isPresent());
        assertEquals(countBefore, page0After.get().getDocumentCount(), "entryCount must not be incremented again");
        assertEquals(sizeBefore, page0After.get().getSizeBytes(), "pageSize must not be incremented again");
    }

    @Test
    public void test_a_failed_relocation_insert_preserves_the_original() throws Exception {
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString("reloc"));
        object.add("source", new JsonString("original"));
        save.setDocument(object);
        save.set_id("reloc");
        assertEquals(OperationStatus.OK, processor.processMessage(save).getStatus());

        final var cache = IocContainer.get(Cache.class);
        final var pkIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        final var idxEntry = pkIndex.stream().filter(entry -> entry.getValue().equals("reloc")).findFirst()
                .orElseThrow();
        final var broken = new DbEntry();
        broken.setProjectName(TestGlobals.PROJECT);
        broken.setCollectionName(TestGlobals.COLL);
        broken.set_id("reloc");

        assertThrows(Exception.class, () -> SaveOperationHelper.relocateOnGrowUpdate(TestGlobals.PROJECT,
                TestGlobals.COLL, broken, idxEntry, pkIndex));

        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id("reloc");
        final var response = processor.processMessage(find);
        assertInstanceOf(FindByIdResponse.class, response);
        assertEquals("original", ((FindByIdResponse) response).getDocument().get("source").asJsonString().getValue(),
                "a relocation commits with one pk.idx row, so a failure before it leaves the original in place");
    }

    @Test
    public void test_a_failed_relocation_queues_no_event() throws Exception {
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString("reloc-event"));
        save.setDocument(object);
        save.set_id("reloc-event");
        assertEquals(OperationStatus.OK, processor.processMessage(save).getStatus());
        final var cache = IocContainer.get(Cache.class);
        final var pkIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        final var idxEntry = pkIndex.stream().filter(entry -> entry.getValue().equals("reloc-event")).findFirst()
                .orElseThrow();
        final var taskManager = IocContainer.get(BackgroundTaskManager.class);
        final var sharedQueue = TestUtils.getPrivateField(taskManager, "lanes", BackgroundLanes.class);
        final var isolatedQueue = new BackgroundLanes(1);
        final var wasDraining = TestUtils.getPrivateField(taskManager, "draining", Boolean.class);
        final var sharedInFlight = TestUtils.getPrivateField(taskManager, "inFlight",
                java.util.concurrent.atomic.AtomicInteger.class);
        TestUtils.setPrivateField(taskManager, "lanes", isolatedQueue);
        TestUtils.setPrivateField(taskManager, "inFlight", new java.util.concurrent.atomic.AtomicInteger());
        TestUtils.setPrivateField(taskManager, "draining", false);
        try {
            assertNoEventIsQueued(cache, idxEntry, pkIndex, isolatedQueue);
        } finally {
            TestUtils.setPrivateField(taskManager, "draining", wasDraining);
            TestUtils.setPrivateField(taskManager, "inFlight", sharedInFlight);
            TestUtils.setPrivateField(taskManager, "lanes", sharedQueue);
        }
    }

    private static void assertNoEventIsQueued(Cache cache, org.ccg.mpp.data.PkIndexEntry idxEntry,
            java.util.List<org.ccg.mpp.data.PkIndexEntry> pkIndex, BackgroundLanes queue) throws Exception {
        final var broken = new DbEntry();
        broken.setProjectName(TestGlobals.PROJECT);
        broken.setCollectionName(TestGlobals.COLL);
        broken.set_id("reloc-event");

        assertThrows(Exception.class, () -> SaveOperationHelper.relocateOnGrowUpdate(TestGlobals.PROJECT,
                TestGlobals.COLL, broken, idxEntry, pkIndex));

        assertTrue(
                TestUtils.queuedEvents(queue).stream().noneMatch(
                        event -> event instanceof DocumentEvent entity && "reloc-event".equals(entity.getId())),
                "nothing moved, so there is no delete or insert to maintain");
        assertTrue(cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .anyMatch(entry -> entry.getValue().equals("reloc-event")), "the original is still indexed");
    }
}
