package org.ccg.mpp.cluster;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.DebugSessionDescriptor;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;

public class DebugSessionRelay {
    private final Logger logger = Logger.logFor(DebugSessionRelay.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);

    public boolean clustered() {
        return clusterConfig.isEnabled() && membershipService.getSelf() != null;
    }

    public String selfNode() {
        final var self = membershipService.getSelf();
        return self != null ? self.address().toString() : Globals.STANDALONE_NODE_ID;
    }

    public List<String> sync(DebugSessionDescriptor descriptor) {
        final var acked = new ArrayList<String>();
        acked.add(selfNode());
        if (!clustered()) {
            return acked;
        }
        final var self = membershipService.getSelf();
        final var pending = new ArrayList<Future<String>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (final var member : membershipService.membershipView().peers(self)) {
                pending.add(executor.submit(() -> syncWith(member.address(), descriptor)));
            }
            for (final var future : pending) {
                final var node = awaitQuietly(future);
                if (node != null) {
                    acked.add(node);
                }
            }
        }
        return acked;
    }

    public boolean sendEvent(String origin, String sessionId, String frameJson) {
        final var message = PeerRequest.message(ClusterMessageType.DEBUG_EVENT);
        message.setDebugSessionId(sessionId);
        message.setForwardBody(frameJson);
        try {
            final var response = pool.request(NodeAddress.parse(origin), message,
                    clusterConfig.replicationAckTimeoutMs());
            return response.getType() != ClusterMessageType.DEBUG_EVENT_ACK || response.isDebugSessionKnown();
        } catch (Exception e) {
            logger.warning("Could not relay a debug event to " + origin + ": " + e.getMessage());
            return true;
        }
    }

    public String forward(String node, String requestJson, String actingUser) {
        final var message = PeerRequest.message(ClusterMessageType.DEBUG_COMMAND);
        message.setForwardBody(requestJson);
        message.setActingUser(actingUser);
        try {
            final var response = pool.request(NodeAddress.parse(node), message,
                    clusterConfig.replicationAckTimeoutMs());
            return response.getType() == ClusterMessageType.DEBUG_COMMAND_ACK ? response.getForwardBody() : null;
        } catch (Exception e) {
            logger.warning("Could not forward a debug command to " + node + ": " + e.getMessage());
            return null;
        }
    }

    public void broadcast(String requestJson, String actingUser) {
        if (!clustered()) {
            return;
        }
        final var self = membershipService.getSelf();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (final var member : membershipService.membershipView().peers(self)) {
                executor.execute(() -> forward(member.address().toString(), requestJson, actingUser));
            }
        }
    }

    private String syncWith(NodeAddress address, DebugSessionDescriptor descriptor) {
        final var message = PeerRequest.message(ClusterMessageType.DEBUG_SYNC);
        message.setDebugSession(descriptor);
        try {
            final var response = pool.request(address, message, clusterConfig.replicationAckTimeoutMs());
            return response.getType() == ClusterMessageType.DEBUG_SYNC_ACK ? address.toString() : null;
        } catch (Exception e) {
            logger.warning("Could not share a debug session with " + address + ": " + e.getMessage());
            return null;
        }
    }

    private static String awaitQuietly(Future<String> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
