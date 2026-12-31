package org.ccg.mpp.cluster;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.TriggerRunRow;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.TriggerRunResolution;

public class TriggerRunDirectory {
    private final Logger logger = Logger.logFor(TriggerRunDirectory.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);

    public List<TriggerRunRow> localRuns(TriggerRunStatus filter) {
        return TriggerRunResolution.localRows(filter);
    }

    public List<JsonObject> listClusterWide(TriggerRunStatus filter) {
        final var now = System.currentTimeMillis();
        final var selfNodeId = selfNodeId();
        final var rows = new ArrayList<JsonObject>();
        for (final var run : localRuns(filter)) {
            rows.add(toJson(run, selfNodeId, now));
        }
        if (!clusterConfig.isEnabled()) {
            return rows;
        }
        final var self = membershipService.getSelf();
        for (final var member : membershipService.membershipView().peers(self)) {
            final var memberNodeId = member.getNodeId();
            for (final var run : requestList(member, filter)) {
                rows.add(toJson(run, memberNodeId, now));
            }
        }
        return rows;
    }

    public boolean resolveClusterWide(String runId, String decision) {
        if (TriggerRunResolution.resolveLocal(runId, decision)) {
            return true;
        }
        if (!clusterConfig.isEnabled()) {
            return false;
        }
        final var self = membershipService.getSelf();
        String failure = null;
        for (final var member : membershipService.membershipView().peers(self)) {
            final var response = request(member.address(), resolveMessage(runId, decision));
            if (response == null) {
                continue;
            }
            if (response.getType() == ClusterMessageType.ERROR) {
                failure = failureOf(member.getNodeId(), response);
                logger.warning(failure);
            } else if (response.isTriggerRunResolved()) {
                return true;
            }
        }
        if (failure != null) {
            throw new IllegalStateException(failure);
        }
        return false;
    }

    private String selfNodeId() {
        return membershipService.getSelf() != null
                ? membershipService.getSelf().getNodeId()
                : Globals.STANDALONE_NODE_ID;
    }

    private JsonObject toJson(TriggerRunRow run, String nodeId, long now) {
        final var row = new JsonObject();
        row.addProperty("triggerRunId", run.getTriggerRunId());
        row.addProperty("nodeId", nodeId);
        row.addProperty("status", run.getStatus());
        row.addProperty("project", run.getProject());
        row.addProperty("collection", run.getCollection());
        row.addProperty("triggerName", run.getTriggerName());
        row.addProperty("procedureName", run.getProcedureName());
        row.addProperty("event", run.getEvent());
        row.addProperty("attempts", (long) run.getAttempts());
        row.addProperty("lastError", run.getLastError());
        row.addProperty("ageMs", now - run.getFiredAt());
        row.addProperty("nextAttemptAt", run.getNextAttemptAt());
        return row;
    }

    private List<TriggerRunRow> requestList(NodeInfo member, TriggerRunStatus filter) {
        final var message = PeerRequest.message(ClusterMessageType.LIST_TRIGGER_RUNS);
        message.setTriggerRunStatus(filter == null ? null : filter.name());
        final var response = request(member.address(), message);
        if (response == null) {
            return List.of();
        }
        if (response.getType() == ClusterMessageType.ERROR) {
            throw new IllegalStateException(failureOf(member.getNodeId(), response));
        }
        return response.getTriggerRuns() == null ? List.of() : response.getTriggerRuns();
    }

    private static ClusterMessage resolveMessage(String runId, String decision) {
        final var message = PeerRequest.message(ClusterMessageType.RESOLVE_TRIGGER_RUN);
        message.setTriggerRunId(runId);
        message.setTriggerRunDecision(decision);
        return message;
    }

    private ClusterMessage request(NodeAddress address, ClusterMessage message) {
        try {
            return pool.request(address, message, clusterConfig.replicationAckTimeoutMs());
        } catch (Exception e) {
            logger.warning(message.getType() + " request to " + address + " failed: " + e.getMessage());
            return null;
        }
    }

    private static String failureOf(String nodeId, ClusterMessage response) {
        return "Node " + nodeId + " answered: " + response.getErrorMessage();
    }
}
