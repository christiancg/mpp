package org.ccg.mpp.simplejs.host;

public interface ScriptSocket extends AutoCloseable {
    int read(byte[] into, int length);

    void write(byte[] bytes);

    void startTls(TlsSettings settings);

    boolean tls();

    @Override
    void close();
}
