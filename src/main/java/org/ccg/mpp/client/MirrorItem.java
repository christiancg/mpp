package org.ccg.mpp.client;

public record MirrorItem(Kind kind, String name, String collection, String relativePath) {
    public enum Kind {
        SHARED_MODULE, PROCEDURE, SERVICE_SOURCE, RESOURCE, SCHEMA, TRIGGER, SCHEDULE, ENTRYPOINT, MIDDLEWARE, MOUNT, FILE, DOCUMENT
    }
}
