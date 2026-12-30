package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;

public class SaveRequest extends OperationRequest {
    private String _id;
    private JsonObject document;
    private BaseOperator condition;
    private transient List<FieldAssignment> set;
    private transient List<String> unset;
    private boolean failOnUpdate;
    private transient boolean backgroundFollowOn;

    public SaveRequest(String projectName, String collectionName) {
        super(OperationType.SAVE, projectName, collectionName);
    }

    public String get_id() {
        return _id;
    }

    public void set_id(String _id) {
        this._id = _id;
    }

    public JsonObject getDocument() {
        return document;
    }

    public void setDocument(JsonObject document) {
        this.document = document;
    }

    public BaseOperator getCondition() {
        return condition;
    }

    public void setCondition(BaseOperator condition) {
        this.condition = condition;
    }

    public List<FieldAssignment> getSet() {
        return set == null ? List.of() : set;
    }

    public void setSet(List<FieldAssignment> set) {
        this.set = set;
    }

    public List<String> getUnset() {
        return unset == null ? List.of() : unset;
    }

    public void setUnset(List<String> unset) {
        this.unset = unset;
    }

    public boolean changesFields() {
        return set != null || unset != null;
    }

    public boolean updatesMatches() {
        return condition != null || changesFields();
    }

    public BaseOperator matchCondition() {
        return condition != null
                ? condition
                : new FieldOperator(FieldOperatorType.EQUALS, Globals.PK_FIELD, new JsonString(_id));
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
