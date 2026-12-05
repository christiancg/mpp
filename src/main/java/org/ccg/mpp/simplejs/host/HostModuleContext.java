package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.internal.EventLoop;

public record HostModuleContext(HostBindings host, EventLoop eventLoop, InterpreterOps ops, Intrinsics intrinsics,
        RunResources resources) {
}
