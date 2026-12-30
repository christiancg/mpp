package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.InvalidFilePathException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.req.DeleteStaticMountRequest;
import org.ccg.mpp.ops.req.ListStaticMountsRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveStaticMountRequest;
import org.ccg.mpp.ops.resp.ListStaticMountsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveStaticMountResponse;
import org.ccg.mpp.ops.site.MountPathPrefix;
import org.ccg.mpp.ops.site.MountTable;

public final class StaticMountOperationHelper {
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final MountTable mountTable = IocContainer.get(MountTable.class);
    private static final String URL_FIELD = "url";

    private StaticMountOperationHelper() {
    }

    public static OperationResponse process(OperationRequest request, String actingUser) {
        return switch (request) {
            case SaveStaticMountRequest save -> OperationResponse.respondOrError(OperationType.SAVE_STATIC_MOUNT,
                    ErrorCode.ERROR_SAVING_STATIC_MOUNT, () -> executeSave(save, actingUser));
            case DeleteStaticMountRequest delete -> OperationResponse.respondOrError(OperationType.DELETE_STATIC_MOUNT,
                    ErrorCode.ERROR_DELETING_STATIC_MOUNT, () -> executeDelete(delete, actingUser));
            case ListStaticMountsRequest list -> OperationResponse.respondOrError(OperationType.LIST_STATIC_MOUNTS,
                    ErrorCode.ERROR_LISTING_STATIC_MOUNTS, () -> executeList(list));
            default -> throw new IllegalArgumentException("Not a static mount operation: " + request.getType());
        };
    }

    public static OperationResponse executeSave(SaveStaticMountRequest request, String actingUser) {
        final StaticMountDefinition.Serving serving;
        try {
            serving = servingOf(request);
        } catch (IllegalArgumentException | InvalidFilePathException e) {
            return invalid(e.getMessage());
        }
        final var projectName = request.getProjectName();
        return OperationLocks.withProjectShared(projectName, OperationType.SAVE_STATIC_MOUNT,
                ErrorCode.ERROR_SAVING_STATIC_MOUNT, () -> saveUnderProjectBarrier(request, serving, actingUser));
    }

    static StaticMountDefinition.Serving servingOf(SaveStaticMountRequest request) throws InvalidFilePathException {
        final var indexFile = request.getIndexFile() == null
                ? StaticMountDefinition.DEFAULT_INDEX_FILE
                : blankToNull(request.getIndexFile());
        final var cacheControl = request.getCacheControl() == null
                ? StaticMountDefinition.DEFAULT_CACHE_CONTROL
                : request.getCacheControl();
        return new StaticMountDefinition.Serving(MountPathPrefix.normalized(request.getPathPrefix()),
                ProjectFilePath.parse(request.getDirectory()).toString(), indexFile,
                blankToNull(request.getFallbackFile()), cacheControl, request.isServeHidden());
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static OperationResponse saveUnderProjectBarrier(SaveStaticMountRequest request,
            StaticMountDefinition.Serving serving, String actingUser) throws IOException, InterruptedException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.SAVE_STATIC_MOUNT, projectName);
        }
        locks.lock(projectName, Globals.STATIC_MOUNTS_FOLDER);
        try {
            final var existing = cache.getStaticMount(projectName, request.getName());
            final var refusal = refusalUnderLock(request, serving, existing, actingUser);
            if (refusal != null) {
                return refusal;
            }
            final var definition = newDefinition(request, serving, existing, actingUser);
            StoredDefinitions.writeStaticMount(projectName, definition.getName(), definition.toJsonObject());
            cache.putStaticMount(projectName, definition);
            mountTable.reload(projectName);
            return new SaveStaticMountResponse("Static mount saved successfully", definition.getVersion());
        } finally {
            locks.release(projectName, Globals.STATIC_MOUNTS_FOLDER);
        }
    }

    private static OperationResponse refusalUnderLock(SaveStaticMountRequest request,
            StaticMountDefinition.Serving serving, StaticMountDefinition existing, String actingUser)
            throws IOException {
        final var projectName = request.getProjectName();
        if (request.conflictsWith(existing == null ? 0L : existing.getVersion())) {
            return new OperationResponse(OperationType.SAVE_STATIC_MOUNT, ErrorCode.DEFINITION_VERSION_CONFLICT);
        }
        final var foreign = existing == null
                ? null
                : ProcedureBindingGuard.foreignDefinitionRefusal(OperationType.SAVE_STATIC_MOUNT, projectName,
                        existing.getDefiner(), actingUser);
        if (foreign != null) {
            return foreign;
        }
        final var names = fs.metadataFiles().listStaticMountNames(projectName);
        final var max = existing == null
                ? quotas.reached(projectName, ProjectQuota.STATIC_MOUNTS, names.size())
                : OptionalLong.empty();
        if (max.isPresent()) {
            return new OperationResponse(OperationType.SAVE_STATIC_MOUNT,
                    ErrorCode.TOO_MANY_STATIC_MOUNTS.getDefaultMessage() + " (" + max.getAsLong() + ")",
                    ErrorCode.TOO_MANY_STATIC_MOUNTS);
        }
        final var colliding = OnDiskNameRegistry.collidingDefinition(names, request.getName());
        if (colliding != null) {
            return new OperationResponse(OperationType.SAVE_STATIC_MOUNT, ErrorCode.NAME_COLLIDES_ON_DISK, colliding);
        }
        return prefixTaken(projectName, names, request.getName(), serving.pathPrefix());
    }

    private static OperationResponse prefixTaken(String projectName, List<String> names, String savedName,
            String pathPrefix) {
        for (final var name : names) {
            final var other = name.equals(savedName) ? null : cache.getStaticMount(projectName, name);
            if (other != null && pathPrefix.equals(other.getPathPrefix())) {
                return new OperationResponse(OperationType.SAVE_STATIC_MOUNT,
                        ErrorCode.STATIC_MOUNT_PREFIX_CONFLICT.getDefaultMessage() + ": '" + other.getName() + "'",
                        ErrorCode.STATIC_MOUNT_PREFIX_CONFLICT);
            }
        }
        return null;
    }

    private static StaticMountDefinition newDefinition(SaveStaticMountRequest request,
            StaticMountDefinition.Serving serving, StaticMountDefinition existing, String actingUser) {
        final var version = existing == null ? 1L : existing.getVersion() + 1;
        final var updatedAt = System.currentTimeMillis();
        final var createdAt = existing == null ? updatedAt : existing.getCreatedAt();
        return new StaticMountDefinition(request.getName(), serving, request.isEnabled(), actingUser,
                request.getDescription(), version, createdAt, updatedAt, actingUser);
    }

    private static OperationResponse invalid(String reason) {
        return new OperationResponse(OperationType.SAVE_STATIC_MOUNT,
                ErrorCode.INVALID_STATIC_MOUNT.getDefaultMessage() + ": " + reason, ErrorCode.INVALID_STATIC_MOUNT);
    }

    private static OperationResponse projectNotFound(OperationType type, String projectName) {
        return new OperationResponse(type, "Project '" + projectName + "' not found", ErrorCode.PROJECT_NOT_FOUND);
    }

    public static OperationResponse executeDelete(DeleteStaticMountRequest request, String actingUser)
            throws IOException, InterruptedException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.DELETE_STATIC_MOUNT, projectName);
        }
        locks.lock(projectName, Globals.STATIC_MOUNTS_FOLDER);
        try {
            final var existing = cache.getStaticMount(projectName, request.getName());
            final var foreign = existing == null
                    ? null
                    : ProcedureBindingGuard.foreignDefinitionRefusal(OperationType.DELETE_STATIC_MOUNT, projectName,
                            existing.getDefiner(), actingUser);
            if (foreign != null) {
                return foreign;
            }
            if (fs.metadataFiles().deleteStaticMount(projectName, request.getName())) {
                AdminStamp.tombstone(AdminRecordKey.staticMount(projectName, request.getName()));
            }
            cache.removeStaticMount(projectName, request.getName());
            mountTable.reload(projectName);
            return OperationResponse.ok(OperationType.DELETE_STATIC_MOUNT, "Static mount deleted successfully");
        } finally {
            locks.release(projectName, Globals.STATIC_MOUNTS_FOLDER);
        }
    }

    private static OperationResponse executeList(ListStaticMountsRequest request) throws IOException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.LIST_STATIC_MOUNTS, projectName);
        }
        final var result = new ArrayList<JsonObject>();
        for (final var definition : mountsIn(projectName)) {
            final var json = definition.toJsonObject();
            json.addProperty(URL_FIELD, EntrypointOperationHelper.urlOf(projectName, definition.getPathPrefix()));
            result.add(json);
        }
        return new ListStaticMountsResponse("Ok", result);
    }

    public static List<StaticMountDefinition> mountsIn(String projectName) throws IOException {
        final var result = new ArrayList<StaticMountDefinition>();
        for (final var name : fs.metadataFiles().listStaticMountNames(projectName)) {
            final var definition = cache.getStaticMount(projectName, name);
            if (definition != null) {
                result.add(definition);
            }
        }
        return result;
    }

    public static boolean disable(String projectName, StaticMountDefinition served, String reason)
            throws IOException, InterruptedException {
        final var budget = OperationLocks.lockBudgetMillis(false);
        if (!locks.tryLockProjectShared(projectName, budget)) {
            return false;
        }
        try {
            if (!locks.tryLockWrite(projectName, Globals.STATIC_MOUNTS_FOLDER, budget)) {
                return false;
            }
            try {
                final var existing = cache.getStaticMount(projectName, served.getName());
                if (existing == null || !existing.isEnabled() || existing.getVersion() != served.getVersion()) {
                    return false;
                }
                final var disabled = existing.disabledCopy(reason, System.currentTimeMillis());
                StoredDefinitions.writeStaticMount(projectName, disabled.getName(), disabled.toJsonObject());
                cache.putStaticMount(projectName, disabled);
                mountTable.reload(projectName);
                return true;
            } finally {
                locks.release(projectName, Globals.STATIC_MOUNTS_FOLDER);
            }
        } finally {
            locks.releaseProjectShared(projectName);
        }
    }
}
