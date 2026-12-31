package org.ccg.mpp.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class InsertOnlyGuardTest {
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final Configuration configuration = Configuration.getInstance();

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        assertEquals(OperationStatus.OK, processor.processMessage(request("stored", false)).getStatus());
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", ConfigKey.CACHE_MAX_BYTES.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static SaveRequest request(String id, boolean failOnUpdate) {
        final var object = new JsonObject();
        object.addProperty("v", "x");
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        request.set_id(id);
        request.setFailOnUpdate(failOnUpdate);
        return request;
    }

    private String refusalCode(SaveRequest request) throws Exception {
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            final var response = InsertOnlyGuard.check(request);
            return response == null ? null : response.getErrorCode();
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }

    @Test
    public void test_an_existing_id_is_refused_when_the_flag_is_set() throws Exception {
        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode(), refusalCode(request("stored", true)));
    }

    @Test
    public void test_an_absent_id_passes() throws Exception {
        assertNull(refusalCode(request("absent", true)));
    }

    @Test
    public void test_an_existing_id_passes_without_the_flag() throws Exception {
        assertNull(refusalCode(request("stored", false)));
    }

    @Test
    public void test_a_request_without_an_id_passes() throws Exception {
        assertNull(refusalCode(request(null, true)));
    }

    @Test
    public void test_a_collection_that_cannot_be_cached_is_answered_from_the_primary_key_file() throws Exception {
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", Globals.CACHE_DISABLED);
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode(), refusalCode(request("stored", true)));
        assertNull(refusalCode(request("absent", true)));
    }

    private static BulkSaveRequest batch(boolean failOnUpdate, String... ids) {
        final var documents = new ArrayList<JsonObject>();
        for (final var id : ids) {
            final var document = new JsonObject();
            if (id != null) {
                document.addProperty(Globals.PK_FIELD, id);
            }
            documents.add(document);
        }
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(documents);
        request.setFailOnUpdate(failOnUpdate);
        return request;
    }

    private String bulkRefusal(BulkSaveRequest request) throws Exception {
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            final var response = InsertOnlyGuard.check(request);
            if (response == null) {
                return null;
            }
            assertEquals(OperationType.BULK_SAVE, response.getType());
            assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode(), response.getErrorCode());
            return response.getMessage();
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }

    private static String naming(String ids) {
        return ErrorCode.DOCUMENT_ALREADY_EXISTS.getDefaultMessage() + ": " + ids;
    }

    private static List<String> numbered(int count) {
        return IntStream.range(0, count).mapToObj(i -> "n" + i).toList();
    }

    @Test
    public void test_a_batch_names_only_the_ids_that_exist_in_request_order() throws Exception {
        assertEquals(OperationStatus.OK, processor.processMessage(request("another", false)).getStatus());

        assertEquals(naming("stored"), bulkRefusal(batch(true, "absent", "stored", null)));
        assertEquals(naming("stored, another"), bulkRefusal(batch(true, "stored", "absent", "another")));
    }

    @Test
    public void test_a_batch_with_nothing_stored_passes() throws Exception {
        assertNull(bulkRefusal(batch(true, "absent", "missing", null)));
        assertNull(bulkRefusal(batch(true, null, null)));
        assertNull(bulkRefusal(batch(true, "STORED")));
    }

    @Test
    public void test_a_batch_passes_without_the_flag() throws Exception {
        assertNull(bulkRefusal(batch(false, "stored")));
    }

    @Test
    public void test_a_repeated_existing_id_is_named_once() throws Exception {
        assertEquals(naming("stored"), bulkRefusal(batch(true, "stored", "stored")));
    }

    @Test
    public void test_a_batch_on_a_collection_that_cannot_be_cached_reads_the_primary_key_file() throws Exception {
        TestUtils.setPrivateField(configuration, "cacheMaxBytes", Globals.CACHE_DISABLED);
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        assertEquals(naming("stored"), bulkRefusal(batch(true, "absent", "stored")));
    }

    private static String refusalNaming(int count) {
        return Objects.requireNonNull(InsertOnlyGuard.bulkRefusal(numbered(count))).getMessage();
    }

    @Test
    public void test_only_ten_ids_are_named() {
        final var ten = "n0, n1, n2, n3, n4, n5, n6, n7, n8, n9";

        assertNull(InsertOnlyGuard.bulkRefusal(List.of()));
        assertEquals(naming(ten), refusalNaming(10));
        assertEquals(naming(ten + " and 1 more"), refusalNaming(11));
        assertEquals(naming(ten + " and 490 more"), refusalNaming(500));
    }
}
