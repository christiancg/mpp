package org.ccg.mpp.unit.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cluster.LiveStreamDirectory;
import org.ccg.mpp.cluster.NodeInfo;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.LiveStreamCount;
import org.ccg.mpp.cluster.msg.LiveStreamsPayload;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class LiveStreamDirectoryTest {
    private final Configuration config = Configuration.getInstance();
    private final LiveStreamDirectory directory = IocContainer.get(LiveStreamDirectory.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final LiveStreams streams = mock(LiveStreams.class);
    private boolean origEnabled;
    private PeerConnectionPool origPool;
    private LiveStreams origStreams;

    private static NodeInfo self() {
        return ClusterTestHarness.node("self", 5000);
    }

    private static NodeInfo other() {
        return ClusterTestHarness.node("other", 5001);
    }

    @BeforeEach
    public void setUp() throws Exception {
        origEnabled = config.isClusterEnabled();
        origPool = TestUtils.getPrivateField(directory, "pool", PeerConnectionPool.class);
        origStreams = TestUtils.getPrivateField(directory, "liveStreams", LiveStreams.class);
        TestUtils.setPrivateField(directory, "liveStreams", streams);
        TestUtils.setPrivateField(config, "clusterEnabled", true);
        TestUtils.setPrivateField(membershipService, "members",
                new ConcurrentHashMap<>(Map.of("self", self(), "other", other())));
        TestUtils.setPrivateField(membershipService, "self", self());
        when(streams.countsByProject())
                .thenAnswer(_ -> new TreeMap<>(Map.of("shop", new TreeMap<>(Map.of("orders", 1)))));
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(directory, "pool", origPool);
        TestUtils.setPrivateField(directory, "liveStreams", origStreams);
        TestUtils.setPrivateField(config, "clusterEnabled", origEnabled);
        TestUtils.setPrivateField(membershipService, "members", new ConcurrentHashMap<>());
        TestUtils.setPrivateField(membershipService, "self", null);
    }

    private PeerConnectionPool poolReturning(ClusterMessage reply) throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenReturn(reply);
        TestUtils.setPrivateField(directory, "pool", pool);
        return pool;
    }

    private static ClusterMessage ack(ClusterMessageType type, LiveStreamsPayload payload) {
        final var reply = new ClusterMessage();
        reply.setType(type);
        reply.setLiveStreams(payload);
        return reply;
    }

    private static LiveStreamsPayload counts(LiveStreamCount... counts) {
        final var payload = new LiveStreamsPayload(null, null);
        payload.setCounts(List.of(counts));
        return payload;
    }

    @Test
    public void test_counts_are_local_only_without_clustering() throws Exception {
        TestUtils.setPrivateField(config, "clusterEnabled", false);
        final var pool = poolReturning(ack(ClusterMessageType.LIST_LIVE_STREAMS_ACK, counts()));

        assertEquals(Map.of("shop", Map.of("orders", 1)), directory.countsClusterWide());
        verify(pool, never()).request(any(), any(), anyLong());
    }

    @Test
    public void test_peer_counts_are_summed_and_invalid_rows_dropped() throws Exception {
        poolReturning(ack(ClusterMessageType.LIST_LIVE_STREAMS_ACK,
                counts(new LiveStreamCount("shop", "orders", 2), new LiveStreamCount("shop", "items", 1),
                        new LiveStreamCount("blog", "feed", 4), new LiveStreamCount("a b", "orders", 1),
                        new LiveStreamCount("shop", "ab", 1), new LiveStreamCount("shop", null, 1),
                        new LiveStreamCount("shop", "neg", -3))));

        assertEquals(Map.of("shop", Map.of("orders", 3, "items", 1), "blog", Map.of("feed", 4)),
                directory.countsClusterWide());
    }

    @Test
    public void test_a_peer_that_fails_is_left_out() throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenThrow(new IOException("unreachable"));
        TestUtils.setPrivateField(directory, "pool", pool);

        assertEquals(Map.of("shop", Map.of("orders", 1)), directory.countsClusterWide());
        assertEquals(0, directory.closeClusterWide("shop", null));
    }

    @Test
    public void test_a_wrong_ack_counts_nothing() throws Exception {
        poolReturning(ack(ClusterMessageType.ERROR, counts(new LiveStreamCount("shop", "orders", 9))));

        assertEquals(Map.of("shop", Map.of("orders", 1)), directory.countsClusterWide());
        assertEquals(0, directory.closeClusterWide("shop", "orders"));
    }

    @Test
    public void test_close_sums_the_local_and_peer_counts_and_names_the_target() throws Exception {
        final var closed = new LiveStreamsPayload(null, null);
        closed.setClosed(4);
        final var pool = poolReturning(ack(ClusterMessageType.CLOSE_LIVE_STREAMS_ACK, closed));
        when(streams.closeMatching("shop", "orders")).thenReturn(2);

        assertEquals(6, directory.closeClusterWide("shop", "orders"));
        final var sent = ArgumentCaptor.forClass(ClusterMessage.class);
        verify(pool).request(any(), sent.capture(), anyLong());
        assertEquals(ClusterMessageType.CLOSE_LIVE_STREAMS, sent.getValue().getType());
        assertEquals("shop", sent.getValue().getLiveStreams().getProject());
        assertEquals("orders", sent.getValue().getLiveStreams().getEntrypointName());
    }

    @Test
    public void test_local_counts_flatten_every_project() {
        final var rows = directory.localCounts();

        assertEquals(1, rows.size());
        assertEquals("shop", rows.getFirst().getProject());
        assertEquals("orders", rows.getFirst().getEntrypointName());
        assertEquals(1, rows.getFirst().getOpen());
    }

    @Test
    public void test_a_peer_close_with_invalid_names_touches_nothing() {
        assertEquals(0, directory.localClose(null));
        assertEquals(0, directory.localClose(new LiveStreamsPayload("a b", null)));
        assertEquals(0, directory.localClose(new LiveStreamsPayload("shop", "../x")));
        verify(streams, never()).closeMatching(any(), any());
    }

    @Test
    public void test_a_peer_close_names_the_streams_to_close() {
        when(streams.closeMatching("shop", null)).thenReturn(3);
        when(streams.closeMatching(null, null)).thenReturn(5);

        assertEquals(3, directory.localClose(new LiveStreamsPayload("shop", null)));
        assertEquals(5, directory.localClose(new LiveStreamsPayload(null, null)));
    }

    @Test
    public void test_the_payload_leaves_out_its_null_fields_on_the_wire() {
        final var eJson = IocContainer.get(EJson.class);
        final var message = new ClusterMessage();
        message.setType(ClusterMessageType.CLOSE_LIVE_STREAMS);
        message.setLiveStreams(new LiveStreamsPayload("shop", null));
        final var json = eJson.toJson(message);

        assertFalse(json.contains("entrypoint"), json);
        final var back = eJson.fromJson(json, ClusterMessage.class);
        assertEquals("shop", back.getLiveStreams().getProject());
        assertNull(back.getLiveStreams().getEntrypointName());
    }
}
