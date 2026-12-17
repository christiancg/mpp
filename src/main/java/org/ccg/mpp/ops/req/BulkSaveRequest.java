package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;

public class BulkSaveRequest extends OperationRequest {
    private List<JsonObject> objects;
    private boolean failOnUpdate;
    private transient boolean backgroundFollowOn;

    public BulkSaveRequest(String projectName, String collectionName) {
        super(OperationType.BULK_SAVE, projectName, collectionName);
    }

    public List<JsonObject> getObjects() {
        return objects;
    }

    public void setObjects(List<JsonObject> objects) {
        this.objects = objects;
    }

    public boolean isFailOnUpdate() {
        return failOnUpdate;
    }

    public void setFailOnUpdate(boolean failOnUpdate) {
        this.failOnUpdate = failOnUpdate;
    }

    public boolean isBackgroundFollowOn() {
        return backgroundFollowOn;
    }

    public void setBackgroundFollowOn(boolean backgroundFollowOn) {
        this.backgroundFollowOn = backgroundFollowOn;
    }
}
