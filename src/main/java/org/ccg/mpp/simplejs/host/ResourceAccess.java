package org.ccg.mpp.simplejs.host;

import java.util.List;

public interface ResourceAccess {
    ResourceValue get(String name);

    boolean has(String name);

    List<String> names();

    default String serviceSource(String name) {
        return null;
    }
}
