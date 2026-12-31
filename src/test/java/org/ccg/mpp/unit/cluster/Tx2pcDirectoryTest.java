package org.ccg.mpp.unit.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.NodeInfo;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.Tx2pcDirectory;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.InDoubtTx;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.admin.ClusterRunOperationHelper;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class Tx2pcDirectoryTest {
    private static final String SELF_ADDRESS = "127.0.0.1:5000";
    private static final String OTHER_ADDRESS = "127.0.0.1:5001";
    private final Configuration config = Configuration.getInstance();
    private final Tx2pcDirectory directory = IocContainer.get(Tx2pcDirectory.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private boolean origEnabled;
    private PeerConnectionPool origPool;

    private static NodeInfo self() {
        return ClusterTestHarness.node("self", 5000);
    }

    private static NodeInfo other() {
        return ClusterTestHarness.node("other", 5001);
    }

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origEnabled = config.isClusterEnabled();
        origPool = TestUtils.getPrivateField(directory, "pool", PeerConnectionPool.class);
        TestUtils.setPrivateField(config, "clusterEnabled", true);
        TestUtils.setPrivateField(membershipService, "members",
                new ConcurrentHashMap<>(java.util.Map.of("self", self())));
        TestUtils.setPrivateField(membershipService, "self", self());
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(directory, "pool", origPool);
        TestUtils.setPrivateField(config, "clusterEnabled", origEnabled);
        TestUtils.setPrivateField(membershipService, "members", new ConcurrentHashMap<>());
        TestUtils.setPrivateField(membershipService, "self", null);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private String seedPrepared(String coordinator, List<String> participants) throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        Tx2pcLog.recordParticipantPrepared(transactionId, coordinator, participants,
                List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL)));
        return transactionId;
    }

    private void withOtherMember() throws Exception {
        TestUtils.setPrivateField(membershipService, "members",
                new ConcurrentHashMap<>(java.util.Map.of("self", self(), "other", other())));
    }

    private void poolReturns(List<InDoubtTx> remoteInDoubt) throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenAnswer(_ -> {
            final var reply = new ClusterMessage();
            reply.setType(ClusterMessageType.LIST_TX_ACK);
            reply.setInDoubtTransactions(remoteInDoubt);
            return reply;
        });
        TestUtils.setPrivateField(directory, "pool", pool);
    }

    private void poolAnswersError() throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenAnswer(_ -> {
            final var reply = new ClusterMessage();
            reply.setType(ClusterMessageType.ERROR);
            reply.setErrorMessage("Failed to list in-doubt transactions: disk");
            return reply;
        });
        TestUtils.setPrivateField(directory, "pool", pool);
    }

    private void poolThrows() throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenThrow(new java.io.IOException("unreachable"));
        TestUtils.setPrivateField(directory, "pool", pool);
    }

    @Test
    public void test_local_in_doubt_maps_prepared_markers() throws Exception {
        final var transactionId = seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS, OTHER_ADDRESS));
        final var local = directory.localInDoubt();
        assertEquals(1, local.size());
        final var tx = local.getFirst();
        assertEquals(transactionId, tx.getTransactionId());
        assertEquals(SELF_ADDRESS, tx.getCoordinator());
        assertEquals("PREPARED", tx.getStatus());
        assertTrue(tx.getParticipants().contains(OTHER_ADDRESS));
        assertTrue(tx.getPreparedAt() > 0);
    }

    @Test
    public void test_local_in_doubt_empty_when_no_markers() throws Exception {
        assertTrue(directory.localInDoubt().isEmpty());
    }

    @Test
    public void test_cluster_wide_reachable_coordinator() throws Exception {
        final var transactionId = seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS));
        final var rows = directory.listInDoubtClusterWide();
        assertEquals(1, rows.size());
        final var row = rows.getFirst();
        assertEquals(transactionId, row.get("transactionId").asJsonString().getValue());
        assertTrue(row.get("coordinatorReachable").asJsonBoolean().getValue());
        assertEquals("PREPARED", row.get("perNodeStatus").asJsonObject().get(SELF_ADDRESS).asJsonString().getValue());
    }

    @Test
    public void test_cluster_wide_unreachable_coordinator() throws Exception {
        seedPrepared("127.0.0.1:9999", List.of("127.0.0.1:9999", SELF_ADDRESS));
        final var rows = directory.listInDoubtClusterWide();
        assertEquals(1, rows.size());
        assertFalse(rows.getFirst().get("coordinatorReachable").asJsonBoolean().getValue());
    }

    @Test
    public void test_cluster_wide_aggregates_peer_status() throws Exception {
        final var transactionId = seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS, OTHER_ADDRESS));
        withOtherMember();
        poolReturns(List.of(new InDoubtTx(transactionId, SELF_ADDRESS, List.of(SELF_ADDRESS, OTHER_ADDRESS),
                System.currentTimeMillis(), "PREPARED")));
        final var rows = directory.listInDoubtClusterWide();
        assertEquals(1, rows.size());
        final var perNodeStatus = rows.getFirst().get("perNodeStatus").asJsonObject();
        assertEquals("PREPARED", perNodeStatus.get(SELF_ADDRESS).asJsonString().getValue());
        assertEquals("PREPARED", perNodeStatus.get(OTHER_ADDRESS).asJsonString().getValue());
    }

    @Test
    public void test_cluster_wide_skips_unreachable_peer() throws Exception {
        final var transactionId = seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS));
        withOtherMember();
        poolThrows();
        final var rows = directory.listInDoubtClusterWide();
        assertEquals(1, rows.size());
        assertEquals(transactionId, rows.getFirst().get("transactionId").asJsonString().getValue());
        assertEquals(1, rows.getFirst().get("perNodeStatus").asJsonObject().entrySet().size());
    }

    @Test
    public void test_cluster_wide_fails_when_a_peer_cannot_read_its_transactions() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS, OTHER_ADDRESS));
        withOtherMember();
        poolAnswersError();
        final var failure = assertThrows(IllegalStateException.class, directory::listInDoubtClusterWide);
        assertEquals("Node other answered: Failed to list in-doubt transactions: disk", failure.getMessage());
    }

    @Test
    public void test_list_transactions_answers_an_error_when_a_peer_cannot_read_its_transactions() throws Exception {
        withOtherMember();
        poolAnswersError();
        final var response = ClusterRunOperationHelper.processListTransactions();
        assertEquals(OperationStatus.ERROR, response.getStatus());
        assertEquals("500-24", response.getErrorCode());
    }

    @Test
    public void test_cluster_wide_disabled_returns_local_only() throws Exception {
        TestUtils.setPrivateField(config, "clusterEnabled", false);
        withOtherMember();
        poolThrows();
        final var transactionId = seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS));
        final var rows = directory.listInDoubtClusterWide();
        assertEquals(1, rows.size());
        assertEquals(transactionId, rows.getFirst().get("transactionId").asJsonString().getValue());
    }

    @Test
    public void test_cluster_wide_empty_when_no_in_doubt() throws Exception {
        assertTrue(directory.listInDoubtClusterWide().isEmpty());
    }
}
