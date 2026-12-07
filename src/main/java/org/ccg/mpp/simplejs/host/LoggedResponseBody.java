package org.ccg.mpp.simplejs.host;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.ccg.mpp.log.Logger;

final class LoggedResponseBody extends FilterInputStream {
    private static final Logger logger = Logger.logFor(JdkNetworkAccess.class);

    private final String host;

    LoggedResponseBody(InputStream body, String host) {
        super(body);
        this.host = host;
    }

    @Override
    public int read() throws IOException {
        try {
            return super.read();
        } catch (IOException failure) {
            throw logged(failure);
        }
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public int read(byte[] buffer, int offset, int length) throws IOException {
        try {
            return super.read(buffer, offset, length);
        } catch (IOException failure) {
            throw logged(failure);
        }
    }

    private IOException logged(IOException failure) {
        logger.info("fetch to " + host + " failed while reading the body: " + failure);
        return failure;
    }
}
