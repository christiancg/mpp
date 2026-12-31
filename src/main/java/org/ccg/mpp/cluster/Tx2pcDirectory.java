package org.ccg.mpp.cluster;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.InDoubtTx;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.Tx2pcLog;

public class Tx2pcDirectory {
    private final Logger logger = Logger.logFor(Tx2pcDirectory.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);

    public List<InDoubtTx> localInDoubt() throws Exception {
        final var result = new ArrayList<InDoubtTx>();
        for (final var transactionId : Tx2pcLog.preparedTransactionIds()) {
            final var marker = Tx2pcLog.readParticipantMarker(transactionId);
            if (marker == null) {
                continue;
            }
            result.add(new InDoubtTx(transactionId, marker.coordinatorAddress(), marker.participants(),
                    marker.preparedAt(), Tx2pcLog.Status.PREPARED.name()));
        }
        return result;
    }

    public List<String> participantsOf(String transactionId) throws Exception {
        final var marker = Tx2pcLog.readParticipantMarker(transactionId);
        if (marker != null) {
            return marker.participants();
        }
        if (!clusterConfig.isEnabled()) {
            return List.of();
        }
        IllegalStateException unreadable = null;
        for (final var peer : membershipService.membershipView().peers(membershipService.getSelf())) {
            try {
                for (final var tx : requestListTx(peer)) {
                    if (tx.getTransactionId().equals(transactionId)) {
                        return tx.getParticipants();
                    }
                }
            } catch (IllegalStateException failed) {
                unreadable = failed;
            }
        }
        if (unreadable != null) {
            throw unreadable;
        }
        return List.of();
    }

    public List<JsonObject> listInDoubtClusterWide() throws Exception {
        final var now = System.currentTimeMillis();
        final var byTransactionId = new LinkedHashMap<String, Aggregate>();
        final var selfAddress = membershipService.getSelf() != null
                ? membershipService.getSelf().address().toString()
                : Globals.STANDALONE_NODE_ID;
        for (final var tx : localInDoubt()) {
            merge(byTransactionId, selfAddress, tx);
        }
        final var aliveAddresses = new HashSet<String>();
        aliveAddresses.add(selfAddress);
        if (clusterConfig.isEnabled()) {
            final var self = membershipService.getSelf();
            for (final var member : membershipService.membershipView().aliveMembers()) {
                final var memberAddress = member.address().toString();
                aliveAddresses.add(memberAddress);
                if (self != null && member.getNodeId().equals(self.getNodeId())) {
                    continue;
                }
                for (final var tx : requestListTx(member)) {
                    merge(byTransactionId, memberAddress, tx);
                }
            }
        }
        final var rows = new ArrayList<JsonObject>();
        for (final var aggregate : byTransactionId.values()) {
            rows.add(aggregate.toJson(now, aliveAddresses));
        }
        return rows;
    }

    private void merge(LinkedHashMap<String, Aggregate> byTransactionId, String nodeAddress, InDoubtTx tx) {
        final var aggregate = byTransactionId.computeIfAbsent(tx.getTransactionId(), Aggregate::new);
        aggregate.observe(nodeAddress, tx);
    }

    private List<InDoubtTx> requestListTx(NodeInfo member) {
        final var response = request(member.address());
        if (response == null) {
            return List.of();
        }
        if (response.getType() == ClusterMessageType.ERROR) {
            throw new IllegalStateException("Node " + member.getNodeId() + " answered: " + response.getErrorMessage());
        }
        return response.getInDoubtTransactions() == null ? List.of() : response.getInDoubtTransactions();
    }

    private ClusterMessage request(NodeAddress address) {
        try {
            return pool.request(address, PeerRequest.message(ClusterMessageType.LIST_TX),
                    clusterConfig.replicationAckTimeoutMs());
        } catch (Exception e) {
            logger.warning("LIST_TRANSACTIONS request to " + address + " failed: " + e.getMessage());
            return null;
        }
    }

    private static final class Aggregate {
        private final String transactionId;
        private String coordinator;
        private final List<String> participants = new ArrayList<>();
        private long earliestPreparedAt = Long.MAX_VALUE;
        private final LinkedHashMap<String, String> perNodeStatus = new LinkedHashMap<>();

        private Aggregate(String transactionId) {
            this.transactionId = transactionId;
        }

        private void observe(String nodeAddress, InDoubtTx tx) {
            if (coordinator == null && tx.getCoordinator() != null) {
                coordinator = tx.getCoordinator();
            }
            for (final var participant : tx.getParticipants()) {
                if (!participants.contains(participant)) {
                    participants.add(participant);
                }
            }
            if (tx.getPreparedAt() > 0 && tx.getPreparedAt() < earliestPreparedAt) {
                earliestPreparedAt = tx.getPreparedAt();
            }
            perNodeStatus.put(nodeAddress, tx.getStatus());
        }

        private JsonObject toJson(long now, HashSet<String> aliveAddresses) {
            final var row = new JsonObject();
            row.addProperty("transactionId", transactionId);
            row.addProperty("coordinator", coordinator);
            row.addProperty("coordinatorReachable", coordinator != null && aliveAddresses.contains(coordinator));
            final var participantsArray = new JsonArray();
            for (final var participant : participants) {
                participantsArray.add(participant);
            }
            row.add("participants", participantsArray);
            row.addProperty("ageMs", earliestPreparedAt == Long.MAX_VALUE ? 0L : now - earliestPreparedAt);
            final var statuses = new JsonObject();
            perNodeStatus.forEach(statuses::addProperty);
            row.add("perNodeStatus", statuses);
            return row;
        }
    }
}
