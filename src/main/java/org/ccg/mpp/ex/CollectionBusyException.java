package org.ccg.mpp.ex;

public class CollectionBusyException extends RuntimeException {
    private final String collIdentifier;
    private final long waitedMillis;

    public CollectionBusyException(String collIdentifier, long waitedMillis) {
        super(null, null, false, false);
        this.collIdentifier = collIdentifier;
        this.waitedMillis = waitedMillis;
    }

    @Override
    public String getMessage() {
        return "Collection " + collIdentifier + " stayed locked for " + waitedMillis
                + "ms; skipping it rather than waiting on it";
    }
}
