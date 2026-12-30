package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.OptionalLong;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.ProjectFileStore;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.resource.ProjectServiceCpu;
import org.ccg.mpp.ops.resource.ServiceInstances;

final class ProjectQuotaUsage {
    private static final Logger logger = Logger.logFor(ProjectQuotaUsage.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final ProjectFileStore projectFiles = IocContainer.get(ProjectFileStore.class);
    private static final ScriptAdmission scriptAdmission = IocContainer.get(ScriptAdmission.class);
    private static final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);
    private static final ServiceInstances serviceInstances = IocContainer.get(ServiceInstances.class);
    private static final ProjectServiceCpu serviceCpu = IocContainer.get(ProjectServiceCpu.class);

    private ProjectQuotaUsage() {
    }

    static OptionalLong of(String projectName, ProjectQuota quota) {
        try {
            return OptionalLong.of(used(projectName, quota));
        } catch (IOException | RuntimeException unreadable) {
            logger.warning("The " + quota.wireName() + " usage of project '" + projectName + "' could not be read: "
                    + unreadable.getMessage());
            return OptionalLong.empty();
        }
    }

    private static long used(String projectName, ProjectQuota quota) throws IOException {
        final var metadata = fs.metadataFiles();
        return switch (quota) {
            case COLLECTIONS -> cache.getCollectionNamesForProject(projectName).size();
            case PROCEDURES -> metadata.listProcedureNames(projectName).size();
            case SCHEDULES -> metadata.listScheduleNames(projectName).size();
            case ENTRYPOINTS -> metadata.listEntrypointNames(projectName).size();
            case MIDDLEWARES -> metadata.listMiddlewareNames(projectName).size();
            case STATIC_MOUNTS -> metadata.listStaticMountNames(projectName).size();
            case RESOURCES -> metadata.listResourceNames(projectName).size();
            case CONCURRENT_SCRIPTS -> scriptAdmission.projectSlicesInUse(projectName);
            case LIVE_STREAMS -> liveStreams.openFor(projectName);
            case DATA_BYTES -> StoredTotals.ofProject(projectName).sizeBytes();
            case FILE_BYTES -> projectFiles.totals(projectName).bytes();
            case FILE_ENTRIES -> projectFiles.totals(projectName).entries();
            case SERVICES -> serviceInstances.usageOf(projectName).instances();
            case SERVICE_MEMORY_BYTES -> serviceInstances.usageOf(projectName).reservedMemoryBytes();
            case SERVICE_INSTRUCTIONS_PER_SECOND -> serviceCpu.recentPerSecond(projectName);
        };
    }
}
