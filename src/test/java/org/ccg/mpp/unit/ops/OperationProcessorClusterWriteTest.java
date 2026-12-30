package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;
import org.ccg.mpp.cluster.MembershipView;
import org.ccg.mpp.cluster.NodeInfo;
import org.ccg.mpp.cluster.NodeState;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fault.FaultAction;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ClusterWriteHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.DeleteResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.SaveResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class OperationProcessorClusterWriteTest {
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final OwnershipManager ownership = IocContainer.get(OwnershipManager.class);
    private final Configuration config = Configuration.getInstance();
    private final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private IntConsumer origHalt;
    private boolean origEnabled;
    private int origExpected;

    private static NodeInfo node(String id, int port) {
        return new NodeInfo(id, "127.0.0.1", port, NodeState.ALIVE, 1L, 1L);
    }

    private static SaveRequest save(String id) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        request.setDocument(object);
        request.set_id(id);
        return request;
    }

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origEnabled = config.isClusterEnabled();
        origExpected = config.getClusterExpectedSize();
        TestUtils.setPrivateField(config, "clusterEnabled", true);
        origHalt = TestUtils.getPrivateField(faultInjector, "halt", IntConsumer.class);
    }

    @AfterEach
    public void tearDown() throws Exception {
        faultInjector.releaseAll();
        TestUtils.setPrivateField(faultInjector, "enabled", false);
        TestUtils.setPrivateField(faultInjector, "halt", origHalt);
        TestUtils.setPrivateField(config, "clusterEnabled", origEnabled);
        TestUtils.setPrivateField(config, "clusterExpectedSize", origExpected);
        ownership.setSelfNodeId(null);
        ownership.onMembershipChanged(new MembershipView(List.of()));
        TestUtils.setPrivateField(membershipService, "members", new ConcurrentHashMap<>());
        TestUtils.setPrivateField(membershipService, "self", null);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void configureMembership(int expectedSize, NodeInfo self, NodeInfo... peers) throws Exception {
        TestUtils.setPrivateField(config, "clusterExpectedSize", expectedSize);
        final var members = new ConcurrentHashMap<String, NodeInfo>();
        members.put(self.getNodeId(), self);
        for (final var peer : peers) {
            members.put(peer.getNodeId(), peer);
        }
        TestUtils.setPrivateField(membershipService, "members", members);
        TestUtils.setPrivateField(membershipService, "self", self);
        ownership.setSelfNodeId(self.getNodeId());
        ownership.onMembershipChanged(membershipService.membershipView());
    }

    @Test
    public void test_single_node_owner_save_succeeds() throws Exception {
        configureMembership(1, node("self", 9990));
        final var response = processor.processMessage(save("c1"));
        assertInstanceOf(SaveResponse.class, response);
        assertEquals(OperationStatus.OK, response.getStatus());
    }

    @Test
    public void test_owner_bulk_save_and_delete_succeed() throws Exception {
        configureMembership(1, node("self", 9990));
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString("c2"));
        bulk.setDocuments(List.of(object));
        assertInstanceOf(BulkSaveResponse.class, processor.processMessage(bulk));

        final var delete = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        delete.set_id("c2");
        assertInstanceOf(DeleteResponse.class, processor.processMessage(delete));
    }

    @Test
    public void test_save_rejected_without_quorum() throws Exception {
        configureMembership(3, node("self", 9990));
        final var response = processor.processMessage(save("c3"));
        assertEquals("503-2", response.getErrorCode());
    }

    @Test
    public void test_save_rejected_when_not_owner() throws Exception {
        configureMembership(2, node("self", 9990), node("other", 9991));
        String ownedByOther = null;
        for (var i = 0; i < 500 && ownedByOther == null; i++) {
            if (!ownership.isOwner(TestGlobals.PROJECT, "coll-" + i)) {
                ownedByOther = "coll-" + i;
            }
        }
        final var request = new SaveRequest(TestGlobals.PROJECT, ownedByOther);
        final var object = new JsonObject();
        object.add("_id", new JsonString("c4"));
        request.setDocument(object);
        request.set_id("c4");
        final var response = processor.processMessage(request);
        assertEquals("421-1", response.getErrorCode());
    }

    @Test
    public void test_an_insert_on_a_node_that_lost_ownership_is_refused_as_not_owner() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        assertEquals(OperationStatus.OK, processor.processMessage(save("held")).getStatus());
        final var peer = peerOwningTheTestCollection(self);
        assertNotNull(peer);
        final var insert = save("held");
        insert.setFailOnUpdate(true);

        assertEquals("421-1", processor.processMessage(insert).getErrorCode());
    }

    private static BulkSaveRequest bulkInsert(String... ids) {
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(Arrays.stream(ids).map(id -> save(id).getDocument()).toList());
        bulk.setFailOnUpdate(true);
        return bulk;
    }

    @Test
    public void test_a_bulk_insert_on_a_node_that_lost_ownership_is_refused_as_not_owner() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        assertEquals(OperationStatus.OK, processor.processMessage(save("held")).getStatus());
        assertNotNull(peerOwningTheTestCollection(self));

        assertEquals("421-1", processor.processMessage(bulkInsert("held")).getErrorCode());
    }

    @Test
    public void test_a_refused_bulk_insert_is_answered_without_waiting_for_an_unreachable_replica() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        assertEquals(OperationStatus.OK, processor.processMessage(save("held")).getStatus());
        configureMembership(2, self, peerLeavingTheTestCollectionTo(self));

        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode(),
                processor.processMessage(bulkInsert("fresh", "held")).getErrorCode());
        configureMembership(1, self);
        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id("fresh");
        assertEquals(OperationStatus.NOT_FOUND, processor.processMessage(find).getStatus());
    }

    private NodeInfo peerLeavingTheTestCollectionTo(NodeInfo self) {
        for (var i = 0; i < 500; i++) {
            final var peer = node("peer-" + i, 9991);
            ownership.onMembershipChanged(new MembershipView(List.of(self, peer)));
            if (ownership.isOwner(TestGlobals.PROJECT, TestGlobals.COLL)) {
                return peer;
            }
        }
        throw new AssertionError("no peer leaves the collection to this node");
    }

    private String collectionOwnedByOther() {
        for (var i = 0; i < 500; i++) {
            if (!ownership.isOwner(TestGlobals.PROJECT, "coll-" + i)) {
                return "coll-" + i;
            }
        }
        return null;
    }

    private NodeInfo peerOwningTheTestCollection(NodeInfo self) {
        for (var i = 0; i < 500; i++) {
            final var peer = node("peer-" + i, 9991);
            ownership.onMembershipChanged(new MembershipView(List.of(self, peer)));
            if (!ownership.isOwner(TestGlobals.PROJECT, TestGlobals.COLL)) {
                return peer;
            }
        }
        return null;
    }

    private void armHalt(IntConsumer onHalt) throws Exception {
        armHaltAt(FaultPoint.WRITE_OWNERSHIP_RECHECKED, onHalt);
    }

    private void armHaltAt(FaultPoint point, IntConsumer onHalt) throws Exception {
        TestUtils.setPrivateField(faultInjector, "enabled", true);
        TestUtils.setPrivateField(faultInjector, "halt", onHalt);
        faultInjector.arm(point, FaultAction.HALT, null);
    }

    @Test
    public void test_the_ownership_fault_point_fires_only_after_the_re_check_passes() throws Exception {
        configureMembership(2, node("self", 9990), node("other", 9991));
        final var halts = new CopyOnWriteArrayList<Integer>();
        armHalt(halts::add);
        final var refused = ClusterWriteHelper.refusalUnderLock(OperationType.SAVE, TestGlobals.PROJECT,
                collectionOwnedByOther());
        assertNotNull(refused);
        assertEquals("421-1", refused.getErrorCode());
        assertTrue(halts.isEmpty(), "a refused write must not reach the point");
        configureMembership(1, node("self", 9990));
        assertNull(ClusterWriteHelper.refusalUnderLock(OperationType.SAVE, TestGlobals.PROJECT, TestGlobals.COLL));
        assertEquals(List.of(137), halts);
    }

    @Test
    public void test_the_owner_probe_point_fires_only_after_the_re_check_passes() throws Exception {
        configureMembership(2, node("self", 9990), node("other", 9991));
        final var halts = new CopyOnWriteArrayList<Integer>();
        armHaltAt(FaultPoint.WRITE_OWNER_PROBED, halts::add);
        assertNotNull(ClusterWriteHelper.refusalUnderLock(OperationType.DELETE, TestGlobals.PROJECT,
                collectionOwnedByOther()));
        assertTrue(halts.isEmpty(), "a refused write must not reach the probe point");
        configureMembership(1, node("self", 9990));
        assertNull(ClusterWriteHelper.refusalUnderLock(OperationType.DELETE, TestGlobals.PROJECT, TestGlobals.COLL));
        assertEquals(List.of(137), halts);
    }

    @Test
    public void test_a_write_that_lost_ownership_after_applying_answers_outcome_unknown() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        final var peer = peerOwningTheTestCollection(self);
        assertNotNull(peer);
        ownership.onMembershipChanged(new MembershipView(List.of(self)));
        armHalt(_ -> ownership.onMembershipChanged(new MembershipView(List.of(self, peer))));

        final var response = processor.processMessage(save("moved"));

        assertEquals("503-8", response.getErrorCode());
        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id("moved");
        assertEquals(OperationStatus.OK, processor.processMessage(find).getStatus(),
                "the write applied locally, so refusing it as not applied would be a lie");
    }

    private static DeleteRequest deleteWhereFlagged(String collName) {
        final var request = new DeleteRequest(TestGlobals.PROJECT, collName);
        request.setCondition(new FieldOperator(FieldOperatorType.EQUALS, "flag", new JsonString("x")));
        return request;
    }

    private SaveRequest flagged(String id) {
        final var request = save(id);
        request.getDocument().add("flag", new JsonString("x"));
        return request;
    }

    @Test
    public void test_owner_conditional_delete_succeeds() throws Exception {
        configureMembership(1, node("self", 9990));
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("f1")));
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("f2")));

        final var response = processor.processMessage(deleteWhereFlagged(TestGlobals.COLL));

        assertEquals(2L, assertInstanceOf(ConditionalDeleteResponse.class, response).getDeletedCount());
    }

    @Test
    public void test_conditional_delete_rejected_when_not_owner() throws Exception {
        configureMembership(2, node("self", 9990), node("other", 9991));

        final var response = processor.processMessage(deleteWhereFlagged(collectionOwnedByOther()));

        assertEquals("421-1", response.getErrorCode());
    }

    @Test
    public void test_a_conditional_delete_that_lost_ownership_before_reserving_deletes_nothing() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("kept")));
        final var peer = peerOwningTheTestCollection(self);
        assertNotNull(peer);
        ownership.onMembershipChanged(new MembershipView(List.of(self)));
        armHalt(_ -> ownership.onMembershipChanged(new MembershipView(List.of(self, peer))));

        final var response = processor.processMessage(deleteWhereFlagged(TestGlobals.COLL));

        assertEquals("421-1", response.getErrorCode());
        ownership.onMembershipChanged(new MembershipView(List.of(self)));
        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id("kept");
        assertEquals(OperationStatus.OK, processor.processMessage(find).getStatus(),
                "a reservation refused for a lost ownership deletes nothing");
    }

    private static SaveRequest saveWhereFlagged(String collName) {
        final var request = new SaveRequest(TestGlobals.PROJECT, collName);
        request.setCondition(new FieldOperator(FieldOperatorType.EQUALS, "flag", new JsonString("x")));
        final var patch = new JsonObject();
        patch.add("flag", new JsonString("y"));
        request.setDocument(patch);
        return request;
    }

    @Test
    public void test_owner_conditional_save_succeeds() throws Exception {
        configureMembership(1, node("self", 9990));
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("u1")));
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("u2")));

        final var response = processor.processMessage(saveWhereFlagged(TestGlobals.COLL));

        assertEquals(2L, assertInstanceOf(ConditionalSaveResponse.class, response).getUpdatedCount());
    }

    @Test
    public void test_conditional_save_rejected_when_not_owner() throws Exception {
        configureMembership(2, node("self", 9990), node("other", 9991));

        final var response = processor.processMessage(saveWhereFlagged(collectionOwnedByOther()));

        assertEquals("421-1", response.getErrorCode());
    }

    @Test
    public void test_a_conditional_save_that_lost_ownership_after_the_recheck_is_an_unknown_outcome() throws Exception {
        final var self = node("self", 9990);
        configureMembership(1, self);
        assertInstanceOf(SaveResponse.class, processor.processMessage(flagged("kept")));
        final var peer = peerOwningTheTestCollection(self);
        assertNotNull(peer);
        ownership.onMembershipChanged(new MembershipView(List.of(self)));
        armHalt(_ -> ownership.onMembershipChanged(new MembershipView(List.of(self, peer))));

        final var response = processor.processMessage(saveWhereFlagged(TestGlobals.COLL));

        assertEquals(ErrorCode.WRITE_OUTCOME_UNKNOWN.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE, response.getType());
        ownership.onMembershipChanged(new MembershipView(List.of(self)));
        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id("kept");
        final var found = assertInstanceOf(FindByIdResponse.class, processor.processMessage(find));
        assertEquals("y", found.getDocument().get("flag").asJsonString().getValue(),
                "the update applied locally, so refusing it as not applied would be a lie");
    }
}
