package org.ccg.mpp.simplejs.host;

import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record HostModuleContext(HostBindings host, EventLoop eventLoop, InterpreterOps ops, Intrinsics intrinsics,
        RunResources resources, Function<String, JsValue> bundledModules) {
    public HostModuleContext(HostBindings host, EventLoop eventLoop, InterpreterOps ops, Intrinsics intrinsics,
            RunResources resources) {
        this(host, eventLoop, ops, intrinsics, resources, null);
    }

    public JsValue bundled(String name) {
        return bundledModules == null ? JsUndefined.getInstance() : bundledModules.apply(name);
    }
}
