package org.ccg.mpp.cluster.msg;

import java.util.List;

public class InDoubtTx {
    private String transactionId;
    private String coordinator;
    private List<String> participants = List.of();
    private long preparedAt;
    private String status;

    @SuppressWarnings("unused")
    public InDoubtTx() {
    }

    public InDoubtTx(String transactionId, String coordinator, List<String> participants, long preparedAt,
            String status) {
        this.transactionId = transactionId;
        this.coordinator = coordinator;
        this.participants = participants == null ? List.of() : participants;
        this.preparedAt = preparedAt;
        this.status = status;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(String transactionId) {
        this.transactionId = transactionId;
    }

    public String getCoordinator() {
        return coordinator;
    }

    public void setCoordinator(String coordinator) {
        this.coordinator = coordinator;
    }

    public List<String> getParticipants() {
        return participants;
    }

    public void setParticipants(List<String> participants) {
        this.participants = participants == null ? List.of() : participants;
    }

    public long getPreparedAt() {
        return preparedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
