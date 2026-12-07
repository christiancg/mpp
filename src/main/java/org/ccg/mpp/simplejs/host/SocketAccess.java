package org.ccg.mpp.simplejs.host;

public interface SocketAccess {
    NetLimits limits();

    ScriptSocket connect(SocketTarget target);
}
