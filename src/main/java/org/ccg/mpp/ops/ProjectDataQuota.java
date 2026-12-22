package org.ccg.mpp.ops;

import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class ProjectDataQuota {
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);

    private ProjectDataQuota() {
    }

    public static OperationResponse check(String projectName, OperationType type) {
        if (Globals.ADMIN_PROJECT_NAME.equals(projectName)) {
            return null;
        }
        final var limit = quotas.limitOf(projectName, ProjectQuota.DATA_BYTES);
        if (ProjectQuota.DATA_BYTES.isUnlimited(limit)) {
            return null;
        }
        final var stored = StoredTotals.ofProject(projectName).sizeBytes();
        if (stored < limit) {
            return null;
        }
        quotas.countRefusal(ProjectQuota.DATA_BYTES);
        return new OperationResponse(type,
                ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED.getDefaultMessage() + " (" + stored + " of " + limit + " bytes)",
                ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED);
    }
}
