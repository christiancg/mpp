package org.ccg.mpp.ops.shared;

import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.GrantRewrite;
import org.ccg.mpp.ops.admin.StoredDefinitions;

public final class SharedModuleScopes {
    private static final Logger logger = Logger.logFor(SharedModuleScopes.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);

    private SharedModuleScopes() {
    }

    public static void forDroppedProject(String projectName, GrantRewrite rewrite) {
        try {
            final var waitMillis = clusterConfig.replicationAckTimeoutMs();
            if (!locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER, waitMillis)) {
                logger.error("Could not remove dropped project '" + projectName + "' from the shared modules: their"
                        + " lock stayed held for " + waitMillis + "ms; a project created later under that name would"
                        + " import them");
                return;
            }
            try {
                pruneHoldingLock(projectName, rewrite);
            } finally {
                locks.release(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            logger.error("Could not remove dropped project '" + projectName + "' from the shared modules; a project"
                    + " created later under that name would import them", failure);
        }
    }

    private static void pruneHoldingLock(String projectName, GrantRewrite rewrite) throws Exception {
        for (final var name : sharedModules.names()) {
            final var definition = readable(name, projectName);
            if (definition != null && definition.listsProject(projectName)) {
                rewrite(definition.withoutProject(projectName), rewrite);
            }
        }
    }

    private static SharedModuleDefinition readable(String name, String projectName) {
        try {
            return sharedModules.get(name);
        } catch (MetadataReadException unreadable) {
            logger.error("Could not read shared module '" + name + "' to remove dropped project '" + projectName
                    + "' from it; a project created later under that name would import it", unreadable);
            return null;
        }
    }

    private static void rewrite(SharedModuleDefinition pruned, GrantRewrite rewrite) throws Exception {
        final var name = pruned.getName();
        if (rewrite instanceof GrantRewrite.Restamp(var into)) {
            StoredDefinitions.writeSharedModule(name, pruned.toJsonObject());
            into.add(AdminRecordKey.sharedModule(name));
        } else {
            StoredDefinitions.rewriteSharedModuleKeepingVersion(name, pruned.toJsonObject());
        }
        sharedModules.put(pruned);
    }
}
