package org.ccg.mpp.simplejs.builtins.fs;

import java.util.List;
import org.ccg.mpp.simplejs.values.JsValue;

@FunctionalInterface
interface FsOperation {
    JsValue apply(List<JsValue> args);
}
