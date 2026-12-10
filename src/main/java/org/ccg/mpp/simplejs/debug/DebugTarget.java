package org.ccg.mpp.simplejs.debug;

import org.ccg.mpp.utils.JsonUtils;

public record DebugTarget(DebugPort port, String module, String source) {
    public String breakpointModule() {
        if (module() != null || source() == null) {
            return module();
        }
        return BreakpointTable.scriptModule(JsonUtils.sha256(source()));
    }
}
