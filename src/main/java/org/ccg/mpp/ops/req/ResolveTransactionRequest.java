package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ResolveTransactionRequest extends OperationRequest {
    public static final String DECISION_COMMIT = "COMMIT";
    public static final String DECISION_ABORT = "ABORT";

    private String transactionId;
    private String decision;

    public ResolveTransactionRequest() {
        super(OperationType.RESOLVE_TRANSACTION, null, null);
    }

    public String getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(String transactionId) {
        this.transactionId = transactionId;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }
}
