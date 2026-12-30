package org.ccg.mpp.ex;

public class DependencyInjectionException extends RuntimeException {
    public DependencyInjectionException(Throwable exception) {
        super("The dependency injection failed", exception);
    }
}
