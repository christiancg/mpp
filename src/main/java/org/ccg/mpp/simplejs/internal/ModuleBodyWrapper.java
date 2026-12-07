package org.ccg.mpp.simplejs.internal;

@FunctionalInterface
public interface ModuleBodyWrapper {
    void around(Runnable body);
}
