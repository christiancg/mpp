package org.ccg.mpp.cluster;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.LiveStreamCount;
import org.ccg.mpp.cluster.msg.LiveStreamsPayload;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.validations.NameValidations;

public class LiveStreamDirectory {
    private final Logger logger = Logger.logFor(LiveStreamDirectory.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);
    private final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);

    public Map<String, Map<String, Integer>> countsClusterWide() {
        final var counts = liveStreams.countsByProject();
        if (!clusterConfig.isEnabled()) {
            return counts;
        }
        final var self = membershipService.getSelf();
        for (final var member : membershipService.membershipView().peers(self)) {
            for (final var count : requestCounts(member.address())) {
                if (NameValidations.isName(count.getProject()) && NameValidations.isName(count.getEntrypointName())
                        && count.getOpen() > 0) {
                    counts.computeIfAbsent(count.getProject(), _ -> new TreeMap<>()).merge(count.getEntrypointName(),
                            count.getOpen(), Integer::sum);
                }
            }
        }
        return counts;
    }

    public int closeClusterWide(String projectName, String entrypointName) {
        var closed = liveStreams.closeMatching(projectName, entrypointName);
        if (!clusterConfig.isEnabled()) {
            return closed;
        }
        final var self = membershipService.getSelf();
        for (final var member : membershipService.membershipView().peers(self)) {
            closed += requestClose(member.address(), projectName, entrypointName);
        }
        return closed;
    }

    public List<LiveStreamCount> localCounts() {
        final var counts = new ArrayList<LiveStreamCount>();
        liveStreams.countsByProject().forEach((project, byEntrypoint) -> byEntrypoint
                .forEach((entrypoint, open) -> counts.add(new LiveStreamCount(project, entrypoint, open))));
        return counts;
    }

    public int localClose(LiveStreamsPayload request) {
        if (request == null || request.getProject() != null && !NameValidations.isName(request.getProject())
                || request.getEntrypointName() != null && !NameValidations.isName(request.getEntrypointName())) {
            logger.warning("Refused a live stream close request from a peer: invalid project or entrypoint name");
            return 0;
        }
        return liveStreams.closeMatching(request.getProject(), request.getEntrypointName());
    }

    private List<LiveStreamCount> requestCounts(NodeAddress address) {
        final var message = PeerRequest.message(ClusterMessageType.LIST_LIVE_STREAMS);
        try {
            final var response = pool.request(address, message, clusterConfig.replicationAckTimeoutMs());
            if (response.getType() == ClusterMessageType.LIST_LIVE_STREAMS_ACK && response.getLiveStreams() != null
                    && response.getLiveStreams().getCounts() != null) {
                return response.getLiveStreams().getCounts();
            }
            return List.of();
        } catch (Exception e) {
            logger.warning("LIST_LIVE_STREAMS request to " + address + " failed: " + e.getMessage());
            return List.of();
        }
    }

    private int requestClose(NodeAddress address, String projectName, String entrypointName) {
        final var message = PeerRequest.message(ClusterMessageType.CLOSE_LIVE_STREAMS);
        message.setLiveStreams(new LiveStreamsPayload(projectName, entrypointName));
        try {
            final var response = pool.request(address, message, clusterConfig.replicationAckTimeoutMs());
            return response.getType() == ClusterMessageType.CLOSE_LIVE_STREAMS_ACK && response.getLiveStreams() != null
                    ? response.getLiveStreams().getClosed()
                    : 0;
        } catch (Exception e) {
            logger.warning("CLOSE_LIVE_STREAMS request to " + address + " failed: " + e.getMessage());
            return 0;
        }
    }
}
