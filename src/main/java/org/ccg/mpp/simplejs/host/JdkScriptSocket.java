package org.ccg.mpp.simplejs.host;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLSocket;
import org.ccg.mpp.log.Logger;

final class JdkScriptSocket implements ScriptSocket {
    private static final Logger logger = Logger.logFor(JdkScriptSocket.class);
    private static final String VERIFY_HOST_NAME = "HTTPS";

    private final String host;
    private final int port;
    private volatile Socket socket;
    private volatile boolean closed;

    JdkScriptSocket(Socket socket, String host, int port) {
        this.socket = socket;
        this.host = host;
        this.port = port;
    }

    @Override
    public int read(byte[] into, int length) {
        try {
            return socket.getInputStream().read(into, 0, length);
        } catch (SocketTimeoutException timedOut) {
            close();
            throw new ScriptSocketException(ScriptSocketException.Kind.TIMED_OUT, "read timed out");
        } catch (IOException error) {
            throw failure("read", error);
        }
    }

    @Override
    public void write(byte[] bytes) {
        try {
            final var out = socket.getOutputStream();
            out.write(bytes);
            out.flush();
        } catch (IOException error) {
            throw failure("write", error);
        }
    }

    @Override
    public void startTls(TlsSettings settings) {
        final var serverName = settings.serverNameOr(host);
        try {
            final var plain = socket;
            final var secured = (SSLSocket) settings.socketFactory().createSocket(plain, serverName, port, true);
            final var parameters = secured.getSSLParameters();
            if (settings.rejectUnauthorized()) {
                parameters.setEndpointIdentificationAlgorithm(VERIFY_HOST_NAME);
            }
            if (!isAddressLiteral(serverName)) {
                parameters.setServerNames(List.of(new SNIHostName(serverName)));
            }
            secured.setSSLParameters(parameters);
            secured.setSoTimeout(plain.getSoTimeout());
            secured.startHandshake();
            socket = secured;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException error) {
            close();
            logger.info("net TLS handshake with " + host + ":" + port + " failed: " + error);
            throw new ScriptSocketException(ScriptSocketException.Kind.TLS_FAILED, "tls handshake failed");
        }
    }

    @Override
    public boolean tls() {
        return socket instanceof SSLSocket;
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            logger.info("net socket to " + host + ":" + port + " did not close cleanly");
        }
    }

    private ScriptSocketException failure(String action, IOException error) {
        if (closed) {
            return new ScriptSocketException(ScriptSocketException.Kind.CLOSED, "connection closed");
        }
        close();
        logger.info("net " + action + " on " + host + ":" + port + " failed: " + error);
        return new ScriptSocketException(ScriptSocketException.Kind.FAILED, action + " failed");
    }

    private static boolean isAddressLiteral(String name) {
        try {
            return InetAddress.ofLiteral(name) != null;
        } catch (IllegalArgumentException notLiteral) {
            return false;
        }
    }
}
