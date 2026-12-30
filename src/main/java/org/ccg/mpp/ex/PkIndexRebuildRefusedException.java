package org.ccg.mpp.ex;

import java.io.IOException;

public final class PkIndexRebuildRefusedException extends IOException {
    public PkIndexRebuildRefusedException(String reason) {
        super(reason);
    }
}
