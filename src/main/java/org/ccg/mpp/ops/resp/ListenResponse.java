package org.ccg.mpp.ops.resp;

import java.util.List;
import java.util.UUID;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ListenResponse extends OperationResponse implements DeliveryTracked {
    private String listenId;
    private List<JsonObject> results;
    private String resultHash;
    private boolean isUpdate;

    public ListenResponse(String listenId, List<JsonObject> results, String resultHash, boolean isUpdate) {
        super(OperationType.LISTEN, OperationStatus.OK, isUpdate ? "Query results updated" : "Listening for changes");
        this.listenId = listenId;
        this.results = results;
        this.resultHash = resultHash;
        this.isUpdate = isUpdate;
    }

    public String getListenId() {
        return listenId;
    }

    public void setListenId(String listenId) {
        this.listenId = listenId;
    }

    public List<JsonObject> getResults() {
        return results;
    }

    public void setResults(List<JsonObject> results) {
        this.results = results;
    }

    public String getResultHash() {
        return resultHash;
    }

    public void setResultHash(String resultHash) {
        this.resultHash = resultHash;
    }

    public boolean isUpdate() {
        return isUpdate;
    }

    public void setUpdate(boolean isUpdate) {
        this.isUpdate = isUpdate;
    }

    public UUID deliveredListenId() {
        return isUpdate || listenId == null ? null : UUID.fromString(listenId);
    }

    @Override
    public UUID deliveredSubscriptionId() {
        return deliveredListenId();
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(results));
    }
}
