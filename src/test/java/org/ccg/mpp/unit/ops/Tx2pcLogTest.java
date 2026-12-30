package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cache.AdminCache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OutcomeMarkers;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.tx.SliceCommit;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TransactionRecordCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class Tx2pcLogTest {
    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @Test
    public void test_participant_marker_round_trip() throws Exception {
        final var transactionId = "11111111-1111-1111-1111-111111111111";
        assertFalse(Tx2pcLog.isPrepared(transactionId));
        Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:9000", List.of("127.0.0.1:9000", "127.0.0.1:9001"),
                List.of("project|collA", "project|collB"));
        assertTrue(Tx2pcLog.isPrepared(transactionId));
        assertTrue(Tx2pcLog.preparedTransactionIds().contains(transactionId));
        final var marker = Tx2pcLog.readParticipantMarker(transactionId);
        assert marker != null;
        assertEquals("127.0.0.1:9000", marker.coordinatorAddress());
        assertEquals(List.of("127.0.0.1:9000", "127.0.0.1:9001"), marker.participants());
        assertEquals(List.of("project|collA", "project|collB"), marker.collections());
        assertTrue(marker.preparedAt() > 0);
        assertEquals(Tx2pcLog.Status.PREPARED, Tx2pcLog.status(transactionId, null));
        Tx2pcLog.deleteParticipantMarker(transactionId);
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_prepare_writes_ops_and_part_in_one_record() throws Exception {
        final var transaction = new Transaction(UUID.randomUUID(), UUID.randomUUID());
        for (final var id : List.of("prepared-a", "prepared-b")) {
            final var document = new JsonObject();
            document.add(Globals.PK_FIELD, new JsonString(id));
            final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
            request.setDocument(document);
            request.set_id(id);
            TransactionOperationHelper.bufferSave(request, transaction);
        }
        final var transactionId = transaction.getTransactionId().toString();
        final var writes = new ArrayList<List<String>>();

        try (var ignored = Mockito.mockStatic(AdminOperationHelper.class, invocation -> {
            if (TransactionRecordCalls.isWrite(invocation)) {
                writes.add(TransactionRecordCalls.insertsOf(invocation).stream().map(AdminTransactionEntry::get_id)
                        .toList());
            }
            return invocation.callRealMethod();
        })) {
            Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:9000", List.of("127.0.0.1:9000"),
                    List.of("project|coll"), transaction.getPendingOps());
        }

        final var expected = new ArrayList<>(transaction.getBufferedOpIds());
        expected.add(Tx2pcLog.participantMarkerId(transactionId));
        assertEquals(List.of(expected), writes, "the ops and the prepared marker land in one record");
        assertTrue(Tx2pcLog.isPrepared(transactionId));
        assertEquals(transaction.getBufferedOpIds(), Tx2pcLog.sliceOpIds(transactionId).stream().sorted().toList());
        assertEquals(2, AdminOperationHelper.readTransactionOps(transaction.getBufferedOpIds()).size());
        AdminOperationHelper.deleteTransactionOps(expected);
        TestUtils.releaseAllLocks();
    }

    @Test
    public void test_outcome_marker_and_status() throws Exception {
        final var committed = "aaaa1111-0000-0000-0000-000000000000";
        final var aborted = "bbbb2222-0000-0000-0000-000000000000";
        assertEquals(Tx2pcLog.Status.NO_RECORD, Tx2pcLog.status(committed, null));
        Tx2pcLog.recordOutcome(committed, true, null);
        Tx2pcLog.recordOutcome(aborted, false, null);
        assertEquals(Tx2pcLog.Status.COMMITTED, Tx2pcLog.status(committed, null));
        assertEquals(Tx2pcLog.Status.ABORTED, Tx2pcLog.status(aborted, null));
        assertTrue(Tx2pcLog.outcomeTransactionIds().contains(committed));
        Tx2pcLog.deleteOutcomeMarker(committed);
        assertEquals(Tx2pcLog.Status.NO_RECORD, Tx2pcLog.status(committed, null));
    }

    @Test
    public void test_garbage_collect_outcomes_drops_aged_keeps_recent() throws Exception {
        final var transactionId = "cccc3333-0000-0000-0000-000000000000";
        Tx2pcLog.recordOutcome(transactionId, true, null);
        Tx2pcLog.garbageCollectOutcomes(Long.MAX_VALUE / 2);
        assertTrue(Tx2pcLog.outcomeTransactionIds().contains(transactionId));
        Tx2pcLog.garbageCollectOutcomes(-1000L);
        assertFalse(Tx2pcLog.outcomeTransactionIds().contains(transactionId));
    }

    @Test
    public void outcomeGcReadsNoMarkerUntilExpired() throws Exception {
        final var transactionIds = List.of("dddd0001-0000-0000-0000-000000000000",
                "dddd0002-0000-0000-0000-000000000000", "dddd0003-0000-0000-0000-000000000000");
        for (final var transactionId : transactionIds) {
            Tx2pcLog.recordOutcome(transactionId, true, null);
        }
        final var inDoubt = "dddd0004-0000-0000-0000-000000000000";
        Tx2pcLog.recordOutcome(inDoubt, true, null);
        Tx2pcLog.recordParticipantPrepared(inDoubt, "127.0.0.1:9000", List.of("127.0.0.1:9000"), List.of("project|c"));

        try (var admin = Mockito.mockStatic(AdminOperationHelper.class, Mockito.CALLS_REAL_METHODS)) {
            Tx2pcLog.garbageCollectOutcomes(Long.MAX_VALUE / 2);
            admin.verify(() -> AdminOperationHelper.deleteTransactionOps(Mockito.anyList()), Mockito.never());

            Tx2pcLog.garbageCollectOutcomes(-1000L);

            admin.verify(() -> AdminOperationHelper.readTransactionOps(Mockito.anyList()), Mockito.never());
            admin.verify(() -> AdminOperationHelper.deleteTransactionOps(Mockito.anyList()), Mockito.times(1));
        }
        assertEquals(List.of(inDoubt), Tx2pcLog.outcomeTransactionIds(),
                "a marker whose slice is still prepared here is never collected");
        Tx2pcLog.deleteParticipantMarker(inDoubt);
    }

    @Test
    public void outcomeMarkersRebuiltAtStartup() throws Exception {
        final var transactionIds = new ArrayList<String>();
        for (var index = 0; index < 5; index++) {
            transactionIds.add(UUID.randomUUID().toString());
            Tx2pcLog.recordOutcome(transactionIds.getLast(), index % 2 == 0, null);
        }
        final var reloaded = new ConcurrentHashMap<String, PkIndexEntry>();
        for (final var row : IocContainer.get(FileSystem.class).readWholePkIndexFile(Globals.ADMIN_PROJECT_NAME,
                Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME)) {
            reloaded.put(row.getValue(), row);
        }
        TestUtils.setPrivateField(IocContainer.get(AdminCache.class), "transactionPkIndexes", reloaded);

        try (var admin = Mockito.mockStatic(AdminOperationHelper.class, Mockito.CALLS_REAL_METHODS)) {
            assertEquals(5, OutcomeMarkers.rebuild());
            admin.verify(() -> AdminOperationHelper.readTransactionOps(Mockito.anyList()), Mockito.times(1));

            Tx2pcLog.garbageCollectOutcomes(60_000L);
            Tx2pcLog.garbageCollectOutcomes(-1000L);

            admin.verify(() -> AdminOperationHelper.readTransactionOps(Mockito.anyList()), Mockito.times(1));
        }
        assertTrue(Tx2pcLog.outcomeTransactionIds().isEmpty());
    }

    @Test
    public void test_coordinator_marker_round_trip() throws Exception {
        final var transactionId = "22222222-2222-2222-2222-222222222222";
        assertFalse(Tx2pcLog.isCommitted(transactionId));
        Tx2pcLog.recordCoordinatorCommit(transactionId, "client-session-1",
                List.of("127.0.0.1:9001", "127.0.0.1:9002"));
        assertTrue(Tx2pcLog.isCommitted(transactionId));
        assertTrue(Tx2pcLog.committedTransactionIds().contains(transactionId));
        assertEquals(List.of("127.0.0.1:9001", "127.0.0.1:9002"), Tx2pcLog.readCoordinatorParticipants(transactionId));
        assertEquals("client-session-1", Tx2pcLog.readCoordinatorSessionId(transactionId));
        Tx2pcLog.deleteCoordinatorMarker(transactionId);
        assertFalse(Tx2pcLog.isCommitted(transactionId));
    }

    @Test
    public void test_coordinator_marker_with_no_session_id_reads_null() throws Exception {
        final var transactionId = "22222222-3333-3333-3333-222222222222";
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of("127.0.0.1:9001"));
        assertNull(Tx2pcLog.readCoordinatorSessionId(transactionId));
    }

    @Test
    public void test_missing_markers_read_empty() throws Exception {
        assertEquals(List.of(), Tx2pcLog.readCoordinatorParticipants("no-such-dtx"));
        assertNull(Tx2pcLog.readCoordinatorSessionId("no-such-dtx"));
        assertNull(Tx2pcLog.readParticipantMarker("no-such-dtx"));
    }

    @Test
    public void test_status_reads_the_decision_after_the_markers_it_answers_from() throws Exception {
        final var transactionId = "dddd4444-0000-0000-0000-000000000000";
        Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:9000", List.of("127.0.0.1:9001"),
                List.of("project|collA"));
        try (MockedStatic<Tx2pcLog> log = Mockito.mockStatic(Tx2pcLog.class, Mockito.CALLS_REAL_METHODS)) {
            log.when(() -> Tx2pcLog.isPrepared(transactionId)).thenAnswer(_ -> {
                Tx2pcLog.recordCoordinatorCommit(transactionId, "session", List.of("127.0.0.1:9001"));
                Tx2pcLog.deleteParticipantMarker(transactionId);
                return false;
            });

            assertEquals(Tx2pcLog.Status.COMMITTED, Tx2pcLog.status(transactionId, null));
        }
    }

    @Test
    public void test_status_recheck_reads_the_outcome_marker_too() throws Exception {
        final var transactionId = "eeee5555-0000-0000-0000-000000000000";
        try (MockedStatic<Tx2pcLog> log = Mockito.mockStatic(Tx2pcLog.class, Mockito.CALLS_REAL_METHODS)) {
            log.when(() -> Tx2pcLog.isCommitted(transactionId)).thenReturn(false);
            Tx2pcLog.recordOutcome(transactionId, false, null);

            assertEquals(Tx2pcLog.Status.ABORTED, Tx2pcLog.status(transactionId, null));
        }
    }

    @Test
    public void test_status_prepared_takes_precedence_over_a_late_decision() throws Exception {
        final var transactionId = "ffff6666-0000-0000-0000-000000000000";
        Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:9000", List.of("127.0.0.1:9000"),
                List.of("project|collA"));
        try (MockedStatic<Tx2pcLog> log = Mockito.mockStatic(Tx2pcLog.class, Mockito.CALLS_REAL_METHODS)) {
            log.when(() -> Tx2pcLog.isCommitted(transactionId)).thenReturn(false);

            assertEquals(Tx2pcLog.Status.PREPARED, Tx2pcLog.status(transactionId, null));
        }
    }

    @Test
    public void test_status_sees_a_local_commit_written_while_it_read_the_prepare_marker() throws Exception {
        final var transactionId = "77777777-0000-0000-0000-000000000000";
        Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:9000", List.of("127.0.0.1:9000"),
                List.of("project|collA"));
        try (MockedStatic<Tx2pcLog> log = Mockito.mockStatic(Tx2pcLog.class, Mockito.CALLS_REAL_METHODS)) {
            log.when(() -> Tx2pcLog.isPrepared(transactionId)).thenAnswer(_ -> {
                SliceCommit.beginFromDurable(transactionId, Tx2pcLog.readParticipantMarker(transactionId));
                return false;
            });

            assertEquals(Tx2pcLog.Status.COMMITTED, Tx2pcLog.status(transactionId, null),
                    "|localcommit replaced |part while status read it; the slice is decided, not unknown");
        }
    }
}
