package org.ccg.mpp.unit.simplejs.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

public final class LoopbackServer implements AutoCloseable {
    private final ServerSocket server;
    private final Mode mode;
    private final byte[] greeting;
    private final SSLContext tls;
    private final boolean needClientAuth;
    private final CountDownLatch endOfStream = new CountDownLatch(1);

    private enum Mode {
        ECHO, SILENT, GREET_AND_CLOSE
    }

    private LoopbackServer(Mode mode, byte[] greeting, SSLContext tls) throws IOException {
        this(mode, greeting, tls, false);
    }

    private LoopbackServer(Mode mode, byte[] greeting, SSLContext tls, boolean needClientAuth) throws IOException {
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.mode = mode;
        this.greeting = greeting;
        this.tls = tls;
        this.needClientAuth = needClientAuth;
        Thread.ofVirtual().start(this::acceptLoop);
    }

    public static LoopbackServer echo() throws IOException {
        return new LoopbackServer(Mode.ECHO, new byte[0], null);
    }

    public static LoopbackServer tlsEcho(SSLContext tls) throws IOException {
        return new LoopbackServer(Mode.ECHO, new byte[0], tls);
    }

    public static LoopbackServer mutualTlsEcho(SSLContext tls) throws IOException {
        return new LoopbackServer(Mode.ECHO, new byte[0], tls, true);
    }

    public static LoopbackServer silent() throws IOException {
        return new LoopbackServer(Mode.SILENT, new byte[0], null);
    }

    public static LoopbackServer greetAndClose(byte[] greeting) throws IOException {
        return new LoopbackServer(Mode.GREET_AND_CLOSE, greeting, null);
    }

    public int port() {
        return server.getLocalPort();
    }

    public boolean awaitEndOfStream(long millis) throws InterruptedException {
        return endOfStream.await(millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                final var accepted = server.accept();
                Thread.ofVirtual().start(() -> serve(accepted));
            } catch (IOException closed) {
                return;
            }
        }
    }

    private void serve(Socket accepted) {
        try (var socket = secured(accepted)) {
            final var out = socket.getOutputStream();
            out.write(greeting);
            out.flush();
            if (mode == Mode.GREET_AND_CLOSE) {
                return;
            }
            pump(socket.getInputStream(), out);
        } catch (IOException ignored) {
            endOfStream.countDown();
        }
    }

    private void pump(InputStream in, OutputStream out) throws IOException {
        final var chunk = new byte[4096];
        var read = in.read(chunk);
        while (read >= 0) {
            if (mode == Mode.ECHO) {
                out.write(chunk, 0, read);
                out.flush();
            }
            read = in.read(chunk);
        }
        endOfStream.countDown();
    }

    private Socket secured(Socket accepted) throws IOException {
        if (tls == null) {
            return accepted;
        }
        final var secured = (SSLSocket) tls.getSocketFactory().createSocket(accepted, null, true);
        secured.setUseClientMode(false);
        secured.setNeedClientAuth(needClientAuth);
        secured.startHandshake();
        return secured;
    }
}
