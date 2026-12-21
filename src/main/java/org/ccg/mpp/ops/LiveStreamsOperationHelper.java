package org.ccg.mpp.ops;

import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.LiveStreamDirectory;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.CloseLiveStreamsRequest;
import org.ccg.mpp.ops.resp.CloseLiveStreamsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class LiveStreamsOperationHelper {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final LiveStreamDirectory liveStreamDirectory = IocContainer.get(LiveStreamDirectory.class);

    private LiveStreamsOperationHelper() {
    }

    public static OperationResponse processCloseLiveStreams(CloseLiveStreamsRequest request) {
        final var projectName = request.getProjectName();
        if (projectName != null && cache.getAdminProjectEntry(projectName) == null) {
            return new OperationResponse(OperationType.CLOSE_LIVE_STREAMS, "Project '" + projectName + "' not found",
                    ErrorCode.PROJECT_NOT_FOUND);
        }
        final var closed = liveStreamDirectory.closeClusterWide(projectName, request.getEntrypointName());
        return new CloseLiveStreamsResponse("Ok", closed);
    }
}
