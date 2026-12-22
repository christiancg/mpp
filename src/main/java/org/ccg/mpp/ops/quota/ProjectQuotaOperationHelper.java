package org.ccg.mpp.ops.quota;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationLocks;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SetProjectQuotasRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ProjectQuotasResponse;

public final class ProjectQuotaOperationHelper {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);

    private ProjectQuotaOperationHelper() {
    }

    public static OperationResponse process(OperationRequest request, String actingUser) {
        final var setRequest = (SetProjectQuotasRequest) request;
        final var projectName = setRequest.getProjectName();
        return OperationResponse.respondOrError(OperationType.SET_PROJECT_QUOTAS,
                ErrorCode.ERROR_UPDATING_PROJECT_QUOTAS, () -> {
                    if (cache.getAdminProjectEntry(projectName) == null) {
                        return new OperationResponse(OperationType.SET_PROJECT_QUOTAS,
                                "Project '" + projectName + "' not found", ErrorCode.PROJECT_NOT_FOUND);
                    }
                    final var changes = setRequest.getQuotaChanges();
                    final var refusal = ceilingRefusal(OperationType.SET_PROJECT_QUOTAS, changes, actingUser);
                    if (refusal != null) {
                        return refusal;
                    }
                    return OperationLocks.withProjectShared(projectName, OperationType.SET_PROJECT_QUOTAS,
                            ErrorCode.ERROR_UPDATING_PROJECT_QUOTAS, () -> update(projectName, changes));
                });
    }

    public static OperationResponse ceilingRefusal(OperationType type, List<QuotaChanges.Change> changes,
            String actingUser) {
        if (isAdmin(actingUser)) {
            return null;
        }
        final var above = QuotaChanges.aboveDefault(changes, quotas);
        if (above == null) {
            return null;
        }
        return new OperationResponse(type, ErrorCode.QUOTA_ABOVE_DEFAULT, above.quota().wireName() + " " + above.value()
                + " is above the server default " + quotas.defaultOf(above.quota()));
    }

    public static Map<String, Long> initialQuotas(List<QuotaChanges.Change> changes) {
        return QuotaChanges.applied(Map.of(), changes);
    }

    private static boolean isAdmin(String username) {
        final var user = username == null ? null : cache.getAdminUserEntry(username);
        return user != null && user.isAdmin();
    }

    private static OperationResponse update(String projectName, List<QuotaChanges.Change> changes) throws Exception {
        if (!AdminOperationHelper.updateProjectQuotas(projectName, current -> QuotaChanges.applied(current, changes))) {
            return new OperationResponse(OperationType.SET_PROJECT_QUOTAS, "Project '" + projectName + "' not found",
                    ErrorCode.PROJECT_NOT_FOUND);
        }
        return new ProjectQuotasResponse("Project quotas updated successfully", projectName,
                ProjectQuotaStats.limitsOf(projectName));
    }
}
