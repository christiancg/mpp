package org.ccg.mpp.ops;

import java.util.Set;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.utils.FieldPathMemo;

record MidOperatorScope(PipelineContext context, MapResultBudget budget, Set<String> writtenRoots,
        FieldPathMemo paths) {
    void guardResult(JsonBaseElement value) {
        context.guardResultValue(EJsonInterop.estimatedBytes(value));
    }
}
