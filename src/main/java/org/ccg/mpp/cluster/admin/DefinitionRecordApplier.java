package org.ccg.mpp.cluster.admin;

import java.io.IOException;
import org.ccg.mpp.bckg_ops.ScheduleRegistry;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.SchemaPatternCaps;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.entrypoint.EntrypointRouter;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.ops.site.MountTable;

final class DefinitionRecordApplier {
    private static final Logger logger = Logger.logFor(DefinitionRecordApplier.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private static final CompiledProcedureCache compiledProcedures = IocContainer.get(CompiledProcedureCache.class);
    private static final ScheduleRegistry scheduleRegistry = IocContainer.get(ScheduleRegistry.class);
    private static final EntrypointRouter entrypointRouter = IocContainer.get(EntrypointRouter.class);
    private static final MiddlewareChains middlewareChains = IocContainer.get(MiddlewareChains.class);
    private static final MountTable mountTable = IocContainer.get(MountTable.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ServiceLifecycleHolder serviceLifecycle = IocContainer.get(ServiceLifecycleHolder.class);
    private static final String NOT_A_DEFINITION = "Not a definition record: ";

    private DefinitionRecordApplier() {
    }

    private interface FileChange {
        void apply() throws Exception;
    }

    static boolean install(AdminRecord record) throws Exception {
        final var key = record.key();
        return underLock(key, () -> {
            if (!AdminRecords.stillOutranks(record)) {
                return;
            }
            writeFile(record);
            invalidate(key);
        });
    }

    static boolean remove(AdminRecord tombstone) throws Exception {
        final var key = tombstone.key();
        return underLock(key, () -> {
            AdminStamp.tombstoneAt(key, tombstone.version());
            if (!tombstone.outranks(AdminRecords.live(key))) {
                return;
            }
            deleteFile(key);
            invalidate(key);
        });
    }

    private static void writeFile(AdminRecord record) throws IOException {
        final var key = record.key();
        final var json = eJson.toJson(record.body());
        switch (key.kind()) {
            case SCHEMA -> {
                fs.metadataFiles().writeCollectionSchema(key.projectName(), key.name(), json);
                SchemaPatternCaps.warnWhenOver(
                        "Stored the replicated schema of "
                                + Cache.getCollectionIdentifier(key.projectName(), key.name()),
                        AdminStamp.unwrappedSchema(record.body()));
            }
            case TRIGGERS -> fs.metadataFiles().writeTriggers(key.projectName(), key.name(), json);
            case PROCEDURE -> fs.metadataFiles().writeProcedure(key.projectName(), key.name(), json);
            case SCHEDULE -> fs.metadataFiles().writeSchedule(key.projectName(), key.name(), json);
            case ENTRYPOINT -> fs.metadataFiles().writeEntrypoint(key.projectName(), key.name(), json);
            case MIDDLEWARE -> fs.metadataFiles().writeMiddleware(key.projectName(), key.name(), json);
            case STATIC_MOUNT -> fs.metadataFiles().writeStaticMount(key.projectName(), key.name(), json);
            case SHARED_MODULE -> fs.metadataFiles().writeSharedModule(key.name(), json);
            case RESOURCE -> fs.metadataFiles().writeResource(key.projectName(), key.name(), json);
            default -> throw new IllegalArgumentException(NOT_A_DEFINITION + key.id());
        }
    }

    private static void deleteFile(AdminRecordKey key) throws IOException {
        switch (key.kind()) {
            case SCHEMA -> fs.metadataFiles().deleteCollectionSchema(key.projectName(), key.name());
            case TRIGGERS -> fs.metadataFiles().deleteTriggers(key.projectName(), key.name());
            case PROCEDURE -> fs.metadataFiles().deleteProcedure(key.projectName(), key.name());
            case SCHEDULE -> fs.metadataFiles().deleteSchedule(key.projectName(), key.name());
            case ENTRYPOINT -> fs.metadataFiles().deleteEntrypoint(key.projectName(), key.name());
            case MIDDLEWARE -> fs.metadataFiles().deleteMiddleware(key.projectName(), key.name());
            case STATIC_MOUNT -> fs.metadataFiles().deleteStaticMount(key.projectName(), key.name());
            case SHARED_MODULE -> fs.metadataFiles().deleteSharedModule(key.name());
            case RESOURCE -> fs.metadataFiles().deleteResource(key.projectName(), key.name());
            default -> throw new IllegalArgumentException(NOT_A_DEFINITION + key.id());
        }
    }

    private static void invalidate(AdminRecordKey key) {
        switch (key.kind()) {
            case SCHEMA -> cache.removeCollectionSchema(key.projectName(), key.name());
            case TRIGGERS -> cache.removeTriggers(key.projectName(), key.name());
            case PROCEDURE -> {
                cache.removeProcedure(key.projectName(), key.name());
                compiledProcedures.invalidateProcedure(key.projectName(), key.name());
            }
            case SCHEDULE -> {
                cache.removeSchedule(key.projectName(), key.name());
                scheduleRegistry.reload(key.projectName());
            }
            case ENTRYPOINT -> {
                cache.removeEntrypoint(key.projectName(), key.name());
                entrypointRouter.reload(key.projectName());
            }
            case MIDDLEWARE -> {
                cache.removeMiddleware(key.projectName(), key.name());
                middlewareChains.reload(key.projectName());
            }
            case STATIC_MOUNT -> {
                cache.removeStaticMount(key.projectName(), key.name());
                mountTable.reload(key.projectName());
            }
            case SHARED_MODULE -> {
                sharedModules.remove(key.name());
                compiledProcedures.invalidateShared(key.name());
            }
            case RESOURCE -> {
                resources.remove(key.projectName(), key.name());
                serviceLifecycle.retire(key.projectName(), key.name());
            }
            default -> throw new IllegalArgumentException(NOT_A_DEFINITION + key.id());
        }
    }

    private static String lockName(AdminRecordKey key) {
        return switch (key.kind()) {
            case PROCEDURE -> Globals.PROCEDURES_FOLDER;
            case SCHEDULE -> Globals.SCHEDULES_FOLDER;
            case ENTRYPOINT -> Globals.ENTRYPOINTS_FOLDER;
            case MIDDLEWARE -> Globals.MIDDLEWARES_FOLDER;
            case STATIC_MOUNT -> Globals.STATIC_MOUNTS_FOLDER;
            case SHARED_MODULE -> Globals.SHARED_MODULES_FOLDER;
            case RESOURCE -> Globals.RESOURCES_FOLDER;
            default -> key.name();
        };
    }

    private static String lockProject(AdminRecordKey key) {
        return key.kind() == AdminRecordKey.Kind.SHARED_MODULE ? Globals.ADMIN_PROJECT_NAME : key.projectName();
    }

    private static boolean underLock(AdminRecordKey key, FileChange change) throws Exception {
        final var waitMillis = clusterConfig.replicationAckTimeoutMs();
        final var lockName = lockName(key);
        final var lockProject = lockProject(key);
        if (!locks.tryLockWrite(lockProject, lockName, waitMillis)) {
            logger.warning("Skipping " + key.id() + ": its lock stayed held for " + waitMillis
                    + "ms. The next round retries it.");
            return false;
        }
        try {
            change.apply();
            return true;
        } finally {
            locks.release(lockProject, lockName);
        }
    }
}
