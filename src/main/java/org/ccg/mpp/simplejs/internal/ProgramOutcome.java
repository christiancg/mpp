package org.ccg.mpp.simplejs.internal;

import java.util.Map;
import org.ccg.mpp.simplejs.values.JsValue;

public record ProgramOutcome(JsValue lastValue, boolean hasReturn, JsValue returnValue, JsValue exportDefault,
        Map<String, JsValue> namedExports, JsValue testReport) {
}
