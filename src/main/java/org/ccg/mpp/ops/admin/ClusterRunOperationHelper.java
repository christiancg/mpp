package org.ccg.mpp.ops.admin;

import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.CancelScriptRunRequest;
import org.ccg.mpp.ops.req.ListTriggerRunsRequest;
import org.ccg.mpp.ops.req.ResolveTransactionRequest;
import org.ccg.mpp.ops.req.ResolveTriggerRunRequest;
import org.ccg.mpp.ops.resp.CancelScriptRunResponse;
import org.ccg.mpp.ops.resp.ListScriptRunsResponse;
import org.ccg.mpp.ops.resp.ListTransactionsResponse;
import org.ccg.mpp.ops.resp.ListTriggerRunsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ResolveTriggerRunResponse;

public final class ClusterRunOperationHelper {

    private static final org.ccg.mpp.cluster.Tx2pcCoordinator tx2pcCoordinator = IocContainer
            .get(org.ccg.mpp.cluster.Tx2pcCoordinator.class);
    private static final org.ccg.mpp.cluster.Tx2pcDirectory tx2pcDirectory = IocContainer
            .get(org.ccg.mpp.cluster.Tx2pcDirectory.class);
    private static final org.ccg.mpp.cluster.ScriptRunDirectory scriptRunDirectory = IocContainer
            .get(org.ccg.mpp.cluster.ScriptRunDirectory.class);
    private static final org.ccg.mpp.cluster.TriggerRunDirectory triggerRunDirectory = IocContainer
            .get(org.ccg.mpp.cluster.TriggerRunDirectory.class);

    private ClusterRunOperationHelper() {
    }

    public static OperationResponse processResolveTransaction(ResolveTransactionRequest request) {
        final var commit = ResolveTransactionRequest.DECISION_COMMIT.equals(request.getDecision());
        return tx2pcCoordinator.forceResolve(request.getTransactionId(), commit);
    }

    public static OperationResponse processListScriptRuns() {
        return OperationResponse.respondOrError(OperationType.LIST_SCRIPT_RUNS, ErrorCode.ERROR_LISTING_SCRIPT_RUNS,
                () -> new ListScriptRunsResponse("Ok", scriptRunDirectory.listClusterWide()));
    }

    public static OperationResponse processCancelScriptRun(CancelScriptRunRequest request) {
        return OperationResponse.respondOrError(OperationType.CANCEL_SCRIPT_RUN, ErrorCode.ERROR_CANCELLING_SCRIPT_RUN,
                () -> new CancelScriptRunResponse("Ok", scriptRunDirectory.cancelClusterWide(request.getRunId())));
    }

    public static OperationResponse processListTriggerRuns(ListTriggerRunsRequest request) {
        return OperationResponse.respondOrError(OperationType.LIST_TRIGGER_RUNS, ErrorCode.ERROR_LISTING_TRIGGER_RUNS,
                () -> {
                    final var filter = request.getStatus() == null || request.getStatus().isBlank()
                            ? null
                            : TriggerRunStatus.valueOf(request.getStatus().toUpperCase(java.util.Locale.ROOT));
                    return new ListTriggerRunsResponse("Ok", triggerRunDirectory.listClusterWide(filter));
                });
    }

    public static OperationResponse processResolveTriggerRun(ResolveTriggerRunRequest request) {
        return OperationResponse.respondOrError(OperationType.RESOLVE_TRIGGER_RUN,
                ErrorCode.ERROR_RESOLVING_TRIGGER_RUN, () -> new ResolveTriggerRunResponse("Ok",
                        triggerRunDirectory.resolveClusterWide(request.getTriggerRunId(), request.getDecision())));
    }

    public static OperationResponse processListTransactions() {
        return OperationResponse.respondOrError(OperationType.LIST_TRANSACTIONS, ErrorCode.ERROR_PROCESSING_TRANSACTION,
                () -> new ListTransactionsResponse("Ok", tx2pcDirectory.listInDoubtClusterWide()));
    }
}
