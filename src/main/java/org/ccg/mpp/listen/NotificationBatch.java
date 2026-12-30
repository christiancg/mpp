package org.ccg.mpp.listen;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

public final class NotificationBatch implements DirtySink, AutoCloseable {
    private final ListenManager manager;
    private final NotificationBatch root;
    private final Set<String> applying = new LinkedHashSet<>();
    private final Set<String> pending = new LinkedHashSet<>();
    private boolean closed;

    private NotificationBatch(ListenManager manager, NotificationBatch root) {
        this.manager = manager;
        this.root = root;
    }

    static NotificationBatch open(ListenManager manager, Collection<String> collIdentifiers) {
        final var batch = new NotificationBatch(manager, null);
        batch.begin(collIdentifiers);
        return batch;
    }

    public NotificationBatch nest(Collection<String> collIdentifiers) {
        final var owner = root == null ? this : root;
        if (owner.closed) {
            return open(manager, collIdentifiers);
        }
        owner.begin(collIdentifiers);
        return new NotificationBatch(manager, owner);
    }

    private void begin(Collection<String> collIdentifiers) {
        final var newlyApplying = new LinkedHashSet<>(collIdentifiers);
        newlyApplying.removeAll(applying);
        applying.addAll(newlyApplying);
        manager.beginApply(newlyApplying);
    }

    @Override
    public void markDirty(String projectName, String collName) {
        if (root != null) {
            root.markDirty(projectName, collName);
        } else if (closed) {
            manager.markDirty(projectName, collName);
        } else {
            pending.add(ListenManager.keyOf(projectName, collName));
        }
    }

    @Override
    public void close() {
        if (root != null || closed) {
            return;
        }
        closed = true;
        manager.endApply(applying);
        for (final var key : pending) {
            manager.enqueueDirty(key);
        }
        manager.releaseHeldBack();
    }
}
