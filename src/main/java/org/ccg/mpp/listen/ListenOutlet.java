package org.ccg.mpp.listen;

import java.util.UUID;

public interface ListenOutlet {
    boolean offer(UUID listenId, String hash, byte[] results);

    void end(UUID listenId, String reason);
}
