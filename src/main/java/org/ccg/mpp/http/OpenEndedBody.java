package org.ccg.mpp.http;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public interface OpenEndedBody extends HttpBody {
    @Override
    default long length() {
        return UNKNOWN_LENGTH;
    }

    @Override
    default void writeTo(OutputStream out) throws IOException {
        writeTo(out, InputStream.nullInputStream(), () -> {
        });
    }

    void writeTo(OutputStream out, InputStream in, Runnable hangUp) throws IOException;
}
