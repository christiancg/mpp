package org.ccg.mpp.unit.cluster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cluster.ClusterServer;
import org.ccg.mpp.cluster.NodeAddress;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ScriptRunClusterIntegrationTest {
    private static final String SECRET = "s";
    private final Configuration config = Configuration.getInstance();
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);
    private final ScriptRunRegistry registry = IocContainer.get(ScriptRunRegistry.class);
    private ClusterServer server;
    private int serverPort;
    private String origSecret;
    private boolean origTls;

    @BeforeEach
    public void setUp() throws Exception {
        origSecret = config.getClusterSecret();
        origTls = config.isClusterTlsEnabled();
        TestUtils.setPrivateField(config, "clusterSecret", SECRET);
        TestUtils.setPrivateField(config, "clusterTlsEnabled", false);
        server = new ClusterServer(0, "127.0.0.1", null);
        server.start();
        serverPort = server.getPort();
    }

    @AfterEach
    public void tearDown() throws Exception {
        registry.list().forEach(run -> registry.unregister(run.runId()));
        pool.closeAll();
        server.stop();
        TestUtils.setPrivateField(config, "clusterSecret", origSecret);
        TestUtils.setPrivateField(config, "clusterTlsEnabled", origTls);
        TestUtils.setPrivateField(membershipService, "members", new ConcurrentHashMap<>());
        TestUtils.setPrivateField(membershipService, "self", null);
    }

    private ClusterMessage send(ClusterMessage message) throws Exception {
        return pool.request(new NodeAddress("127.0.0.1", serverPort), message, 3000);
    }

    private static ClusterMessage message(ClusterMessageType type) {
        return new ClusterMessage(null, type, SECRET, null, null);
    }

    @Test
    public void test_list_script_runs_over_the_wire_reports_the_running_runs() throws Exception {
        final var run = registry.register(ScriptRunKind.CALL_PROCEDURE, "shop", "reprice", "alice", null);
        final var ack = send(message(ClusterMessageType.LIST_SCRIPT_RUNS));
        assertEquals(ClusterMessageType.LIST_SCRIPT_RUNS_ACK, ack.getType());
        assertNotNull(ack.getRunningScripts());
        final var row = ack.getRunningScripts().stream().filter(r -> run.runId().equals(r.getRunId())).findFirst();
        assertTrue(row.isPresent());
        assertEquals("CALL_PROCEDURE", row.get().getKind());
        assertEquals("shop", row.get().getProject());
        assertEquals("reprice", row.get().getName());
        assertEquals("alice", row.get().getUsername());
        assertEquals(run.startedAt(), row.get().getStartedAt());
    }

    @Test
    public void test_list_script_runs_over_the_wire_is_empty_when_nothing_runs() throws Exception {
        final var ack = send(message(ClusterMessageType.LIST_SCRIPT_RUNS));
        assertEquals(ClusterMessageType.LIST_SCRIPT_RUNS_ACK, ack.getType());
        assertTrue(ack.getRunningScripts().isEmpty());
    }

    @Test
    public void test_cancel_script_run_over_the_wire_cancels_the_run() throws Exception {
        final var run = registry.register(ScriptRunKind.RUN_SCRIPT, "shop", null, "alice", null);
        final var message = message(ClusterMessageType.CANCEL_SCRIPT_RUN);
        message.setScriptRunId(run.runId());
        final var ack = send(message);
        assertEquals(ClusterMessageType.CANCEL_SCRIPT_RUN_ACK, ack.getType());
        assertTrue(ack.isScriptRunCancelled());
        assertTrue(run.isCancelled());
    }

    @Test
    public void test_cancel_script_run_over_the_wire_answers_false_for_an_unknown_run() throws Exception {
        final var message = message(ClusterMessageType.CANCEL_SCRIPT_RUN);
        message.setScriptRunId(UUID.randomUUID().toString());
        final var ack = send(message);
        assertEquals(ClusterMessageType.CANCEL_SCRIPT_RUN_ACK, ack.getType());
        assertFalse(ack.isScriptRunCancelled());
    }

    @Test
    public void test_the_wrong_secret_is_rejected_for_both_messages() throws Exception {
        final var list = new ClusterMessage(null, ClusterMessageType.LIST_SCRIPT_RUNS, "wrong", null, null);
        assertEquals(ClusterMessageType.ERROR, send(list).getType());
        final var cancel = new ClusterMessage(null, ClusterMessageType.CANCEL_SCRIPT_RUN, "wrong", null, null);
        cancel.setScriptRunId(UUID.randomUUID().toString());
        assertEquals(ClusterMessageType.ERROR, send(cancel).getType());
    }
}
