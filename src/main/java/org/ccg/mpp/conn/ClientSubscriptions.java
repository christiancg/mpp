package org.ccg.mpp.conn;

import java.util.UUID;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.debug.DebugSessions;

public class ClientSubscriptions {
    private final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private final DebugSessions debugSessions = IocContainer.get(DebugSessions.class);

    public void endAllFor(UUID clientId) {
        try {
            listenManager.unregisterAllForClient(clientId);
        } finally {
            debugSessions.endAllForClient(clientId);
        }
    }

    public void markDelivered(UUID subscriptionId) {
        listenManager.markDelivered(subscriptionId);
        debugSessions.markDelivered(subscriptionId);
    }
}
