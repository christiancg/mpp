package org.ccg.mpp.unit.ops.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.ccg.mpp.cluster.msg.ReplicationOp;
import org.ccg.mpp.cluster.msg.ReplicationPayload;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ReplicatedApplyHelper;
import org.ccg.mpp.ops.ScriptAdmission;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class QuotaEnforcementTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String COLL = TestGlobals.COLL;

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static void setQuotas(Map<String, Long> overrides) throws Exception {
        AdminOperationHelper.updateProjectQuotas(PROJECT, _ -> overrides);
    }

    private static JsonObject document(String id) {
        final var document = new JsonObject();
        document.addProperty("_id", id);
        document.addProperty("payload", "x".repeat(400));
        return document;
    }

    private static SaveRequest save(String id) {
        final var request = new SaveRequest(PROJECT, COLL);
        request.set_id(id);
        request.setDocument(document(id));
        return request;
    }

    private static FindByIdRequest find(String id) {
        final var request = new FindByIdRequest(PROJECT, COLL);
        request.set_id(id);
        return request;
    }

    private static BulkSaveRequest bulk(String... ids) {
        final var request = new BulkSaveRequest(PROJECT, COLL);
        final var objects = new ArrayList<JsonObject>();
        for (final var id : ids) {
            objects.add(document(id));
        }
        request.setDocuments(objects);
        return request;
    }

    @Test
    public void test_saves_stop_at_the_data_quota_and_deletes_reopen_it() throws Exception {
        setQuotas(Map.of("dataBytes", 1_000L));
        assertEquals(OperationStatus.OK, processor.processMessage(save("a")).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(save("b")).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(save("c")).getStatus());

        final var refused = processor.processMessage(save("d"));
        assertEquals(ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getCode(), refused.getErrorCode());
        assertTrue(refused.getMessage().contains("of 1000 bytes"), refused.getMessage());
        assertEquals(ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getCode(),
                processor.processMessage(bulk("e", "f")).getErrorCode());

        final var delete = new DeleteRequest(PROJECT, COLL);
        delete.set_id("a");
        assertEquals(OperationStatus.OK, processor.processMessage(delete).getStatus());
        final var deleteB = new DeleteRequest(PROJECT, COLL);
        deleteB.set_id("b");
        assertEquals(OperationStatus.OK, processor.processMessage(deleteB).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(save("d")).getStatus());
    }

    @Test
    public void test_replicated_and_committed_writes_land_past_the_data_quota() throws Exception {
        final UUID clientId = clientTracker.registerForwardedClient("quota-commit");
        TestUtils.ensureAdminUser(clientTracker.getAuthenticatedUsername(clientId));
        try {
            TransactionOperationHelper.start(clientId);
            final var transaction = clientTracker.getActiveTransaction(clientId);
            assertEquals(OperationStatus.OK,
                    TransactionOperationHelper.bufferSave(save("committed"), transaction).getStatus());
            setQuotas(Map.of("dataBytes", 10L));
            assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
        } finally {
            clientTracker.removeById(clientId);
        }
        assertTrue(ReplicatedApplyHelper.apply(
                new ReplicationPayload(PROJECT, COLL, ReplicationOp.UPSERT, List.of(document("replicated")), null),
                5_000L));
        assertEquals(ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getCode(),
                processor.processMessage(save("client")).getErrorCode());
        assertEquals(OperationStatus.OK, processor.processMessage(find("committed")).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(find("replicated")).getStatus());
    }

    @Test
    public void test_a_transaction_write_is_refused_at_the_data_quota() throws Exception {
        assertEquals(OperationStatus.OK, processor.processMessage(save("a")).getStatus());
        setQuotas(Map.of("dataBytes", 10L));
        final UUID clientId = clientTracker.registerForwardedClient("admin");
        try {
            TransactionOperationHelper.start(clientId, UUID.randomUUID(), 0);
            final var transaction = clientTracker.getActiveTransaction(clientId);
            assertEquals(ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getCode(),
                    TransactionOperationHelper.bufferSave(save("b"), transaction).getErrorCode());
            assertEquals(ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getCode(),
                    TransactionOperationHelper.bufferBulkSave(bulk("c"), transaction).getErrorCode());
        } finally {
            TransactionOperationHelper.rollback(clientId);
            clientTracker.removeById(clientId);
        }
    }

    @Test
    public void test_an_unlimited_data_quota_never_refuses() throws Exception {
        setQuotas(Map.of("dataBytes", 0L));
        for (var i = 0; i < 5; i++) {
            assertEquals(OperationStatus.OK, processor.processMessage(save("doc" + i)).getStatus());
        }
    }

    @Test
    public void test_the_project_script_slices_follow_the_override_and_its_reset() throws Exception {
        final var admission = new ScriptAdmission(0, 0L);
        admission.reconfigure(0, 0L, 10, 3);
        setQuotas(Map.of("concurrentScripts", 1L));
        final var first = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("alice", PROJECT));
        assertEquals(1, admission.projectSlicesInUse(PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("bob", PROJECT));

        setQuotas(Map.of("concurrentScripts", 2L));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("bob", PROJECT));
        final var second = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquire("owner", PROJECT, true));
        assertEquals(2, admission.projectSlicesInUse(PROJECT));

        setQuotas(Map.of());
        final var third = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("carol", PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("dave", PROJECT));
        first.close();
        second.close();
        third.close();
        assertEquals(0, admission.projectSlicesInUse(PROJECT));
        assertEquals(0, admission.projectSlicesInUse("unknown_project"));
    }

    @Test
    public void test_raising_a_pool_created_at_one_opens_the_owners_reserve() throws Exception {
        final var admission = new ScriptAdmission(0, 0L);
        admission.reconfigure(0, 0L, 10, 3);
        setQuotas(Map.of("concurrentScripts", 1L));
        final var first = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("a", PROJECT));
        setQuotas(Map.of("concurrentScripts", 3L));
        final var second = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("b", PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("c", PROJECT));
        final var owner = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquire("owner", PROJECT, true));
        assertEquals(3, admission.projectSlicesInUse(PROJECT));
        owner.close();
        second.close();
        first.close();
        assertEquals(0, admission.projectSlicesInUse(PROJECT));
        setQuotas(Map.of());
    }

    @Test
    public void test_lowering_to_one_counts_a_held_reserved_slot_and_hands_it_back_to_ordinary_runs() throws Exception {
        final var admission = new ScriptAdmission(0, 0L);
        admission.reconfigure(0, 0L, 10, 3);
        final var first = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("a", PROJECT));
        final var second = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("b", PROJECT));
        final var owner = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquire("owner", PROJECT, true));
        setQuotas(Map.of("concurrentScripts", 1L));
        first.close();
        second.close();
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("c", PROJECT));
        owner.close();
        final var ordinary = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("c", PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("d", PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquire("owner", PROJECT, true));
        ordinary.close();
        assertEquals(0, admission.projectSlicesInUse(PROJECT));
    }

    @Test
    public void test_a_lowered_slice_quota_converges_after_the_held_slices_close() throws Exception {
        final var admission = new ScriptAdmission(0, 0L);
        admission.reconfigure(0, 0L, 10, 3);
        final var held = List.of(admission.acquireSlices("a", PROJECT), admission.acquireSlices("b", PROJECT));
        setQuotas(Map.of("concurrentScripts", 1L));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("c", PROJECT));
        held.forEach(permit -> ((ScriptAdmission.Permit) permit).close());
        final var after = assertInstanceOf(ScriptAdmission.Permit.class, admission.acquireSlices("c", PROJECT));
        assertInstanceOf(ScriptAdmission.Refusal.class, admission.acquireSlices("d", PROJECT));
        after.close();
    }

    @Test
    public void test_live_streams_stop_at_the_project_quota() throws Exception {
        final var liveStreams = IocContainer.get(LiveStreams.class);
        setQuotas(Map.of("liveStreams", 1L));
        assertNull(liveStreams.reserve(PROJECT));
        try {
            final var refused = liveStreams.reserve(PROJECT);
            assertNotNull(refused);
            assertEquals(503, refused.status());
            assertEquals(1, liveStreams.openFor(PROJECT));
        } finally {
            liveStreams.unreserve(PROJECT);
        }
        assertEquals(0, liveStreams.openFor(PROJECT));
    }

    @Test
    public void test_quotas_round_trip_on_the_project_record_and_survive_every_copy() {
        final var entry = new AdminProjectEntry("shop", new ArrayList<>(List.of("orders")),
                new ArrayList<>(List.of("ana")), 7L, Map.of("services", 4L, "dataBytes", 1_073_741_824L));
        final var data = entry.getData();
        assertEquals("4", data.get("quotas").asJsonObject().get("services").asJsonString().getValue());
        final var parsed = AdminProjectEntry.fromJsonObject(data);
        assertEquals(entry, parsed);
        assertEquals(entry.hashCode(), parsed.hashCode());
        assertTrue(parsed.toString().contains("services"));
        assertEquals(entry.getQuotas(), entry.withOwners(List.of("bob")).getQuotas());
        assertEquals(entry.getQuotas(), entry.withCollections(List.of()).getQuotas());
        assertEquals(List.of("ana"), entry.withQuotas(Map.of()).getOwners());
        assertNotEquals(entry, entry.withQuotas(Map.of()));

        final var plain = new AdminProjectEntry("shop");
        assertFalse(plain.getData().has("quotas"));
        assertTrue(AdminProjectEntry.fromJsonObject(plain.getData()).getQuotas().isEmpty());
    }
}
