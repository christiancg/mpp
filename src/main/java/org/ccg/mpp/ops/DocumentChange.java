package org.ccg.mpp.ops;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.SaveRequest;

@FunctionalInterface
public interface DocumentChange {
    JsonObject apply(JsonObject stored, PipelineContext context);

    static DocumentChange of(SaveRequest request) {
        return request.changesFields()
                ? new FieldChange(request.getSet(), request.getUnset())
                : (stored, _) -> SavePatch.merged(stored, request.getDocument());
    }
}
