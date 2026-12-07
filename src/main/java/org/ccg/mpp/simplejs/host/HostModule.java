package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.simplejs.values.JsValue;

public interface HostModule {
    String specifier();

    JsValue create(HostModuleContext context);
}
