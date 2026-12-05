package org.ccg.mpp.simplejs.host;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import org.ccg.mpp.log.Logger;

public record JdkSocketAccess(NetLimits limits) implements SocketAccess {
    private static final Logger logger = Logger.logFor(JdkSocketAccess.class);
    private static final String CONNECT_FAILED = "connect failed";

    @Override
    public ScriptSocket connect(SocketTarget target) {
        final var addresses = resolve(target.host());
        if (!target.privateAllowed() && !addresses.stream().allMatch(PublicAddressPolicy::isPublic)) {
            logger.info("net refused " + target.host() + ": it resolves to a non-public address");
            throw new ScriptSocketException(ScriptSocketException.Kind.BLOCKED, "host not allowed");
        }
        var timedOut = false;
        IOException lastFailure = null;
        for (final var address : addresses) {
            final var socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(address, target.port()), millis(target.connectTimeoutMillis()));
                socket.setSoTimeout(millis(target.readTimeoutMillis()));
                socket.setTcpNoDelay(true);
                return new JdkScriptSocket(socket, target.host(), target.port());
            } catch (SocketTimeoutException timeout) {
                closeQuietly(socket);
                timedOut = true;
            } catch (IOException failure) {
                closeQuietly(socket);
                lastFailure = failure;
            }
        }
        if (timedOut) {
            throw new ScriptSocketException(ScriptSocketException.Kind.TIMED_OUT, "connect timed out");
        }
        logger.info("net connect to " + target.host() + ":" + target.port() + " failed: " + lastFailure);
        throw new ScriptSocketException(ScriptSocketException.Kind.FAILED, CONNECT_FAILED);
    }

    private static List<InetAddress> resolve(String host) {
        try {
            return List.of(InetAddress.getAllByName(host));
        } catch (UnknownHostException unknown) {
            logger.info("net could not resolve " + host + ": " + unknown.getMessage());
            throw new ScriptSocketException(ScriptSocketException.Kind.FAILED, CONNECT_FAILED);
        }
    }

    private static int millis(long value) {
        return value <= 0 ? 0 : (int) Math.min(value, Integer.MAX_VALUE);
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            logger.info("net could not close a socket that failed to connect");
        }
    }
}
