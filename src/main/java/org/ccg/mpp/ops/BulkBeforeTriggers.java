package org.ccg.mpp.ops;

import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.validate.SchemaBudget;

public final class BulkBeforeTriggers implements AutoCloseable {
    private final BeforeTriggerContext creates;
    private final BeforeTriggerContext updates;

    private BulkBeforeTriggers(BeforeTriggerContext creates, BeforeTriggerContext updates) {
        this.creates = creates;
        this.updates = updates;
    }

    public static BulkBeforeTriggers open(String projectName, String collName, String actingUser,
            SchemaBudget schemaBudget) {
        final var creates = BeforeTriggerContext.open(projectName, collName, EventType.CREATED, actingUser,
                schemaBudget);
        try {
            return new BulkBeforeTriggers(creates,
                    BeforeTriggerContext.open(projectName, collName, EventType.UPDATED, actingUser, schemaBudget));
        } catch (RuntimeException failure) {
            creates.close();
            throw failure;
        }
    }

    public BeforeTriggerOutcome apply(boolean isUpdate, JsonObject document, String id, OperationType type) {
        final var triggers = isUpdate ? updates : creates;
        return triggers.isEmpty() ? BeforeTriggerOutcome.accepted(document) : triggers.apply(document, id, type);
    }

    @Override
    public void close() {
        try (updates) {
            creates.close();
        }
    }
}
