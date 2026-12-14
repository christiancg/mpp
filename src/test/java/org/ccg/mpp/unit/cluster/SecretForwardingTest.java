package org.ccg.mpp.unit.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.cluster.ClusterRouter;
import org.ccg.mpp.cluster.NodeAddress;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resource.SecretKind;
import org.ccg.mpp.ops.resource.SecretSealer;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SecretForwardingTest extends ClusterConnectionHandlerTestBase {
    private static final String PLAINTEXT = "sk_live_never_on_the_peer_channel_4242";
    private static final String NAME = "stripeKey";
    private final ClusterRouter router = IocContainer.get(ClusterRouter.class);
    private final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private final OwnershipManager ownership = IocContainer.get(OwnershipManager.class);
    private final PeerConnectionPool routerPool = IocContainer.get(PeerConnectionPool.class);
    private final List<String> frames = new CopyOnWriteArrayList<>();
    private final RecordingPool recordingPool = new RecordingPool(frames);

    @BeforeEach
    public void routeThroughAnotherCoordinator() throws Exception {
        ResourceFixtures.installKey();
        ResourceFixtures.clear(TestGlobals.PROJECT);
        final var elsewhere = mock(OwnershipManager.class);
        when(elsewhere.isAdminCoordinator()).thenReturn(false);
        when(elsewhere.adminCoordinatorAddress()).thenReturn(cluster.serverAddress().toString());
        TestUtils.setPrivateField(router, "ownershipManager", elsewhere);
        TestUtils.setPrivateField(router, "pool", recordingPool);
    }

    @AfterEach
    public void restoreRouter() throws Exception {
        TestUtils.setPrivateField(router, "ownershipManager", ownership);
        TestUtils.setPrivateField(router, "pool", routerPool);
        recordingPool.closeAll();
        ResourceFixtures.clear(TestGlobals.PROJECT);
        ResourceFixtures.restoreKey();
    }

    private static String saveSecret(String extra) {
        return "{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"" + TestGlobals.PROJECT + "\",\"name\":\"" + NAME
                + "\",\"kind\":\"secret\"" + extra + "}";
    }

    private OperationResponse routed(String rawJson) {
        final var answer = router.forward(RequestParser.parseRequest(rawJson), rawJson, false,
                ClusterTestHarness.ACTING_ADMIN, null);
        return eJson.fromJson(answer, OperationResponse.class);
    }

    private OperationResponse forwardedWith(JsonObject sealed, String rawJson) throws Exception {
        final var message = envelope(ClusterMessageType.FORWARD_REQUEST);
        message.setForwardBody(rawJson);
        message.setSealedSecret(sealed);
        final var reply = pool.request(cluster.serverAddress(), message, SHORT_ACK_TIMEOUT_MS);
        assertEquals(ClusterMessageType.FORWARD_RESPONSE, reply.getType(), reply.getErrorMessage());
        return eJson.fromJson(reply.getForwardBody(), OperationResponse.class);
    }

    private String storedSealed() {
        final var definition = resources.get(TestGlobals.PROJECT, NAME);
        return definition == null ? null : eJson.toJson(definition.bodyValue(SecretKind.SEALED_FIELD));
    }

    @Test
    public void test_the_receiving_node_seals_before_the_frame_leaves_it() throws Exception {
        final var response = routed(saveSecret(",\"value\":\"" + PLAINTEXT + "\""));

        assertEquals(OperationStatus.OK, response.getStatus(), response.getMessage());
        assertEquals(1, frames.size(), frames::toString);
        final var frame = frames.getFirst();
        assertFalse(frame.contains(PLAINTEXT), frame);
        assertFalse(frame.contains("\\\"value\\\""), frame);
        final var sealed = eJson.fromJson(frame, ClusterMessage.class).getSealedSecret();
        assertEquals(eJson.toJson(sealed), storedSealed(), "the coordinator writes the body the edge sealed");
        assertEquals("\"" + PLAINTEXT + "\"",
                SecretSealer.unseal(ResourceFixtures.KEY, TestGlobals.PROJECT, NAME, sealed));
    }

    @Test
    public void test_a_secret_update_without_a_value_forwards_no_sealed_body() {
        assertEquals(OperationStatus.OK, routed(saveSecret(",\"value\":\"" + PLAINTEXT + "\"")).getStatus());
        final var first = storedSealed();
        frames.clear();

        final var response = routed(saveSecret(",\"description\":\"rotated later\""));

        assertEquals(OperationStatus.OK, response.getStatus(), response.getMessage());
        assertNull(eJson.fromJson(frames.getFirst(), ClusterMessage.class).getSealedSecret());
        assertEquals(first, storedSealed());
    }

    @Test
    public void test_the_coordinator_refuses_a_body_sealed_with_another_key() throws Exception {
        final var other = SecretSealer.seal(SealingKey.generate(), TestGlobals.PROJECT, NAME, "\"x\"");

        final var response = forwardedWith(other, saveSecret(""));

        assertEquals(ErrorCode.ERROR_SAVING_RESOURCE.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("sealed with resource key"), response.getMessage());
        assertNull(storedSealed());
    }

    @Test
    public void test_the_coordinator_refuses_a_body_sealed_for_another_name() throws Exception {
        final var misplaced = SecretSealer.seal(ResourceFixtures.KEY, TestGlobals.PROJECT, "otherName", "\"x\"");

        final var response = forwardedWith(misplaced, saveSecret(""));

        assertEquals(ErrorCode.ERROR_SAVING_RESOURCE.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("cannot be unsealed"), response.getMessage());
        assertNull(storedSealed());
    }

    @Test
    public void test_a_client_can_never_supply_a_sealed_body() {
        final var sealed = eJson.toJson(SecretSealer.seal(ResourceFixtures.KEY, TestGlobals.PROJECT, NAME, "\"x\""));
        final var rawJson = saveSecret(",\"presealed\":" + sealed + ",\"sealedSecret\":" + sealed);

        final var direct = processor.processMessage(RequestParser.parseRequest(rawJson));
        final var routedAnswer = routed(rawJson);

        for (final var response : List.of(direct, routedAnswer)) {
            assertEquals(ErrorCode.INVALID_RESOURCE.getCode(), response.getErrorCode());
            assertTrue(response.getMessage().contains("needs a value when it is created"), response.getMessage());
        }
        assertNull(eJson.fromJson(frames.getFirst(), ClusterMessage.class).getSealedSecret());
        assertNull(storedSealed());
    }

    @Test
    public void test_an_edge_without_a_key_refuses_before_forwarding() {
        IocContainer.get(ResourceKey.class).clear();

        final var response = routed(saveSecret(",\"value\":\"" + PLAINTEXT + "\""));

        assertEquals(ErrorCode.ERROR_SAVING_RESOURCE.getCode(), response.getErrorCode());
        assertTrue(frames.isEmpty(), frames::toString);
        assertTrue(response.getMessage().contains("no resource key is loaded"), response.getMessage());
    }

    private static final class RecordingPool extends PeerConnectionPool {
        private final List<String> frames;

        RecordingPool(List<String> frames) {
            this.frames = frames;
        }

        @Override
        public ClusterMessage request(NodeAddress address, ClusterMessage message, long timeoutMs)
                throws IOException, InterruptedException, TimeoutException {
            frames.add(IocContainer.get(EJson.class).toJson(message));
            return super.request(address, message, timeoutMs);
        }
    }
}
