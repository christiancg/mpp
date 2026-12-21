package org.ccg.mpp.http;

import java.io.IOException;
import java.io.OutputStream;

public interface HttpBody {
    long UNKNOWN_LENGTH = -1;

    long length();

    void writeTo(OutputStream out) throws IOException;
}
