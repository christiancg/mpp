package org.ccg.mpp.unit.cluster;

import static org.ccg.mpp.test.Tx2pcFixtures.SELF_ADDRESS;
import static org.ccg.mpp.test.Tx2pcFixtures.findStatus;
import static org.ccg.mpp.test.Tx2pcFixtures.saveOp;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cluster.HybridClock;
import org.ccg.mpp.cluster.NodeAddress;
import org.ccg.mpp.cluster.NodeInfo;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.Tx2pcCoordinator;
import org.ccg.mpp.cluster.Tx2pcDirectory;
import org.ccg.mpp.cluster.Tx2pcRecovery;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.InDoubtTx;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.Tx2pcFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class Tx2pcForcedOutcomeTest {
    private static final String COORDINATOR = "127.0.0.1:1";
    private static final String PEER = "127.0.0.1:2";
    private static final String OTHER_PEER = "127.0.0.1:3";
    private static final String DOC = "forced-doc";

    private final Configuration config = Configuration.getInstance();
    private final Tx2pcRecovery recovery = IocContainer.get(Tx2pcRecovery.class);
    private final Tx2pcCoordinator coordinator = IocContainer.get(Tx2pcCoordinator.class);
    private final Tx2pcDirectory directory = IocContainer.get(Tx2pcDirectory.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final OwnershipManager ownership = IocContainer.get(OwnershipManager.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final ClusterTestHarness cluster = new ClusterTestHarness();
    private final Map<String, Tx2pcLog.Status> statuses = new HashMap<>();
    private final Map<String, List<InDoubtTx>> listings = new HashMap<>();
    private final Set<String> unreadable = new HashSet<>();
    private final Set<String> committed = ConcurrentHashMap.newKeySet();
    private final String transactionId = UUID.randomUUID().toString();
    private PeerConnectionPool origPool;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origPool = TestUtils.getPrivateField(recovery, "pool", PeerConnectionPool.class);
        cluster.enableAlone();
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong()))
                .thenAnswer(call -> answer(call.<NodeAddress>getArgument(0).toString(), call.getArgument(1)));
        usePool(pool);
    }

    @AfterEach
    public void tearDown() throws Exception {
        usePool(origPool);
        cluster.disable();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void usePool(PeerConnectionPool pool) throws Exception {
        TestUtils.setPrivateField(recovery, "pool", pool);
        TestUtils.setPrivateField(coordinator, "pool", pool);
        TestUtils.setPrivateField(directory, "pool", pool);
    }

    private ClusterMessage answer(String address, ClusterMessage request) throws IOException {
        final var reply = new ClusterMessage();
        if (unreadable.contains(address)) {
            reply.setType(ClusterMessageType.ERROR);
            return reply;
        }
        if (!statuses.containsKey(address)) {
            throw new IOException(address + " is down");
        }
        switch (request.getType()) {
            case TX_STATUS -> {
                reply.setType(ClusterMessageType.TX_STATUS_ACK);
                reply.setTxStatus(statuses.get(address).name());
            }
            case LIST_TX -> {
                reply.setType(ClusterMessageType.LIST_TX_ACK);
                reply.setInDoubtTransactions(listings.getOrDefault(address, List.of()));
            }
            case COMMIT_TX -> {
                committed.add(address);
                reply.setType(ClusterMessageType.COMMIT_TX_ACK);
            }
            default -> reply.setType(ClusterMessageType.ERROR);
        }
        return reply;
    }

    private void seedPrepared(String coordinatorAddress, List<String> participants) throws Exception {
        final var op = saveOp(transactionId, "client", TestGlobals.COLL, DOC);
        op.setVersions(List.of(IocContainer.get(HybridClock.class).next()));
        Tx2pcFixtures.seedPreparedSlice(op, coordinatorAddress, participants);
    }

    private void join(int expectedSize, int... ports) throws Exception {
        final var members = new ConcurrentHashMap<String, NodeInfo>();
        members.put(ClusterTestHarness.SELF, membershipService.getSelf());
        for (final var port : ports) {
            members.put("node-" + port, ClusterTestHarness.node("node-" + port, port));
        }
        TestUtils.setPrivateField(config, "clusterExpectedSize", expectedSize);
        TestUtils.setPrivateField(membershipService, "members", members);
        ownership.onMembershipChanged(membershipService.membershipView());
    }

    private void assertCommitted() {
        assertEquals(OperationStatus.OK, findStatus(DOC));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    private void assertAborted() {
        assertEquals(OperationStatus.NOT_FOUND, findStatus(DOC));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    private void assertInDoubt() {
        assertEquals(OperationStatus.NOT_FOUND, findStatus(DOC));
        assertTrue(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void aRestartedCoordinatorCommitsWhatWasForcedWhileItWasDown() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(PEER, OTHER_PEER, SELF_ADDRESS));
        statuses.put(PEER, Tx2pcLog.Status.PREPARED);
        statuses.put(OTHER_PEER, Tx2pcLog.Status.COMMITTED);

        recovery.recover();

        assertCommitted();
    }

    @Test
    public void aRestartedCoordinatorStillPresumesAbortWhenNobodyForcedAnOutcome() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(PEER, OTHER_PEER, SELF_ADDRESS));
        statuses.put(PEER, Tx2pcLog.Status.PREPARED);
        statuses.put(OTHER_PEER, Tx2pcLog.Status.NO_RECORD);

        recovery.recover();

        assertAborted();
    }

    @Test
    public void aRestartedCoordinatorWaitsForAParticipantThatMayKnowTheOutcome() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(PEER, OTHER_PEER, SELF_ADDRESS));
        statuses.put(PEER, Tx2pcLog.Status.PREPARED);

        recovery.recover();
        assertInDoubt();

        statuses.put(OTHER_PEER, Tx2pcLog.Status.COMMITTED);
        recovery.recover();
        assertCommitted();
    }

    @Test
    public void aParticipantThatCannotReadItsRecordsIsNotTakenForOneWithoutAny() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(PEER, SELF_ADDRESS));
        unreadable.add(PEER);

        recovery.recover();

        assertInDoubt();
    }

    @Test
    public void aRestartedCoordinatorWaitsForAMajorityBeforePresumingAbort() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS));
        join(3);

        recovery.recover();
        assertInDoubt();

        statuses.put(PEER, Tx2pcLog.Status.NO_RECORD);
        join(3, 2);
        recovery.recover();
        assertAborted();
    }

    @Test
    public void theNodeThatForcedTheOutcomeIsAskedEvenIfItHeldNoSlice() throws Exception {
        seedPrepared(SELF_ADDRESS, List.of(SELF_ADDRESS));
        statuses.put(PEER, Tx2pcLog.Status.COMMITTED);
        join(3, 2);

        recovery.recover();

        assertCommitted();
    }

    @Test
    public void aRestartedParticipantAsksTheOthersWhenItsCoordinatorHasNoRecord() throws Exception {
        seedPrepared(COORDINATOR, List.of(PEER, SELF_ADDRESS));
        statuses.put(COORDINATOR, Tx2pcLog.Status.NO_RECORD);
        statuses.put(PEER, Tx2pcLog.Status.COMMITTED);

        recovery.recover();

        assertCommitted();
    }

    @Test
    public void aParticipantThatNeverRestartedDoesNotKeepItsLocksForAnotherThatIsDown() throws Exception {
        seedPrepared(COORDINATOR, List.of(PEER, SELF_ADDRESS));
        statuses.put(COORDINATOR, Tx2pcLog.Status.NO_RECORD);
        final var clientId = clientTracker.registerForwardedClient("edge");
        clientTracker.setActiveTransaction(clientId, new Transaction(UUID.fromString(transactionId), clientId));
        try {
            recovery.recover();
        } finally {
            clientTracker.clearActiveTransaction(clientId);
            clientTracker.removeById(clientId);
        }

        assertAborted();
    }

    @Test
    public void aForcedCommitIsRedrivenToAParticipantThatWasDown() throws Exception {
        seedPrepared(COORDINATOR, List.of(PEER, COORDINATOR, SELF_ADDRESS));
        statuses.put(PEER, Tx2pcLog.Status.PREPARED);
        join(3, 2);

        assertEquals(OperationStatus.OK, coordinator.forceResolve(transactionId, true).getStatus());

        assertCommitted();
        assertEquals(Set.of(PEER), committed);
        assertEquals(Set.of(PEER, COORDINATOR), Set.copyOf(Tx2pcLog.readCoordinatorParticipants(transactionId)));
        recovery.recover();
        assertTrue(Tx2pcLog.isCommitted(transactionId), "the decision is kept until every participant has it");

        statuses.put(COORDINATOR, Tx2pcLog.Status.NO_RECORD);
        recovery.recover();
        assertEquals(Set.of(PEER, COORDINATOR), committed);
        assertFalse(Tx2pcLog.isCommitted(transactionId));
    }

    @Test
    public void aNodeWithoutASliceLearnsTheParticipantsFromTheOthers() throws Exception {
        statuses.put(PEER, Tx2pcLog.Status.PREPARED);
        unreadable.add(OTHER_PEER);
        listings.put(PEER, List.of(new InDoubtTx(UUID.randomUUID().toString(), PEER, List.of(PEER), 1L, "PREPARED"),
                new InDoubtTx(transactionId, COORDINATOR, List.of(PEER, COORDINATOR), 1L, "PREPARED")));
        join(4, 2, 3);

        assertEquals(OperationStatus.OK, coordinator.forceResolve(transactionId, true).getStatus());

        assertEquals(Set.of(PEER, OTHER_PEER, COORDINATOR),
                Set.copyOf(Tx2pcLog.readCoordinatorParticipants(transactionId)));
    }

    @Test
    public void aCommitForcedWhileEveryParticipantIsDownIsRememberedForThem() throws Exception {
        statuses.put(PEER, Tx2pcLog.Status.NO_RECORD);
        join(3, 2);

        assertEquals(OperationStatus.OK, coordinator.forceResolve(transactionId, true).getStatus());
        recovery.recover();

        assertFalse(Tx2pcLog.isCommitted(transactionId), "every node it could name acknowledged the commit");
        assertEquals(Tx2pcLog.Status.COMMITTED, Tx2pcLog.status(transactionId, SELF_ADDRESS),
                "the participants ask this node when they return, and abort what was forced if it forgot");
    }

    @Test
    public void aForcedAbortIsNotRememberedAsACommit() throws Exception {
        join(3, 2);

        assertEquals(OperationStatus.OK, coordinator.forceResolve(transactionId, false).getStatus());

        assertEquals(Tx2pcLog.Status.NO_RECORD, Tx2pcLog.status(transactionId, SELF_ADDRESS));
    }

    @Test
    public void aForcedCommitIsRefusedWhenItsParticipantsCannotBeRead() throws Exception {
        unreadable.add(PEER);
        join(3, 2);

        assertEquals("500-24", coordinator.forceResolve(transactionId, true).getErrorCode());

        assertFalse(Tx2pcLog.isCommitted(transactionId));
    }
}
