package org.ccg.mpp.ex;

public class DurableReplayIncompleteException extends Exception {
    public DurableReplayIncompleteException(String transactionId, String reason) {
        super("Transaction " + transactionId + " did not finish its durable commit: " + reason);
    }
}
