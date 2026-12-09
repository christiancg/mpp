package org.ccg.mpp.ops.shared;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.admin.ProjectVisibility;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.ListSharedModulesRequest;
import org.ccg.mpp.ops.resp.ListSharedModulesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class SharedModuleListing {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);

    private SharedModuleListing() {
    }

    public static OperationResponse list(ListSharedModulesRequest request, String actingUser) throws IOException {
        final var user = actingUser == null ? null : cache.getAdminUserEntry(actingUser);
        final var privileged = actingUser == null || user != null && user.isAdmin();
        final var projectName = request.getProjectName();
        if (projectName != null) {
            final var entry = cache.getAdminProjectEntry(projectName);
            if (entry == null) {
                return new OperationResponse(OperationType.LIST_SHARED_MODULES,
                        "Project '" + projectName + "' not found", ErrorCode.PROJECT_NOT_FOUND);
            }
            if (!privileged && !ProjectVisibility.isVisible(user, entry)) {
                return new OperationResponse(OperationType.LIST_SHARED_MODULES, ErrorCode.NO_PERMISSIONS);
            }
        }
        if (request.isIncludeSource() && !privileged
                && (projectName == null || !AuthorizationChecker.mayReadProcedureSource(user, projectName))) {
            return new OperationResponse(OperationType.LIST_SHARED_MODULES, ErrorCode.SOURCE_REQUIRES_MANAGE);
        }
        final var viewer = privileged ? Viewer.privileged() : new Viewer(user, visibleProjects(user));
        final var result = new ArrayList<JsonObject>();
        for (final var definition : sharedModules.all()) {
            if (projectName == null ? viewer.sees(definition) : definition.isSharedWith(projectName)) {
                result.add(viewer.view(definition, projectName, request.isIncludeSource()));
            }
        }
        return new ListSharedModulesResponse("Ok", result);
    }

    private static List<String> visibleProjects(AdminUserEntry user) {
        return cache.getUserProjectNames().stream()
                .filter(name -> ProjectVisibility.isVisible(user, cache.getAdminProjectEntry(name))).toList();
    }

    private record Viewer(AdminUserEntry user, List<String> projects) {
        static Viewer privileged() {
            return new Viewer(null, null);
        }

        boolean isPrivileged() {
            return projects() == null;
        }

        boolean sees(SharedModuleDefinition definition) {
            return isPrivileged() || definition.isAllProjects()
                    || definition.getProjects().stream().anyMatch(projects::contains);
        }

        JsonObject view(SharedModuleDefinition definition, String projectName, boolean includeSource) {
            if (isPrivileged()) {
                return includeSource ? definition.toJsonObject() : definition.toSummaryJson(true);
            }
            final var visible = definition.visibleTo(projects::contains);
            if (includeSource) {
                return visible.toJsonObject();
            }
            return visible.toSummaryJson(readsSource(definition, projectName));
        }

        private boolean readsSource(SharedModuleDefinition definition, String projectName) {
            final var candidates = projectName != null
                    ? List.of(projectName)
                    : projects.stream().filter(definition::isSharedWith).toList();
            return candidates.stream().anyMatch(name -> AuthorizationChecker.mayReadProcedureSource(user, name));
        }
    }
}
