package org.ccg.mpp.unit.conn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.SocketServer;
import org.ccg.mpp.conn.tls.SelfSignedCertificateGenerator;
import org.ccg.mpp.conn.tls.TlsContextFactory;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class SocketServerTest {
    private static final String LOOPBACK = "127.0.0.1";
    private static final long BIND_WAIT_MS = 5_000L;

    private static int startServing(ExecutorService executor, SSLServerSocketFactory factory) throws Exception {
        final var server = new SocketServer(0, LOOPBACK, factory);
        final var serving = executor.submit(server::serve);
        final var deadline = System.currentTimeMillis() + BIND_WAIT_MS;
        while (!serving.isDone() && System.currentTimeMillis() < deadline) {
            final var bound = TestUtils.getPrivateField(server, "serverSocket", ServerSocket.class);
            if (bound != null) {
                return bound.getLocalPort();
            }
            Thread.onSpinWait();
        }
        return fail("the server did not bind a loopback port");
    }

    private static SSLServerSocketFactory serverFactory(Path keystorePath) {
        SelfSignedCertificateGenerator.generate(keystorePath, "change_it".toCharArray(), "mpp");
        final var config = mock(Configuration.class);
        when(config.getTlsKeystorePath()).thenReturn(keystorePath.toString());
        when(config.getTlsKeystorePassword()).thenReturn("change_it");
        return TlsContextFactory.createServerSocketFactory(config);
    }

    private static SSLContext trustAllClientContext() throws Exception {
        final var trustAll = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        final var context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{trustAll}, null);
        return context;
    }

    @Test
    public void test_a_server_is_not_stopping_until_told_to() {
        final var server = new SocketServer(0);

        assertFalse(server.isStopping());
        server.stopAccepting();
        assertTrue(server.isStopping());
    }

    @Test
    public void test_tls_server_accepts_tls_client(@TempDir Path tempDir) throws Exception {
        final var factory = serverFactory(tempDir.resolve("mpp.p12"));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        final int port = startServing(executor, factory);
        try (SSLSocket socket = (SSLSocket) trustAllClientContext().getSocketFactory().createSocket(LOOPBACK, port)) {
            socket.startHandshake();
            assertTrue(socket.getSession().isValid());
            assertNotNull(socket.getSession().getCipherSuite());
            assertFalse(socket.getSession().getCipherSuite().contains("NULL"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void test_tls_server_rejects_plaintext_client(@TempDir Path tempDir) throws Exception {
        final var factory = serverFactory(tempDir.resolve("mpp.p12"));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        final int port = startServing(executor, factory);
        try {
            String line;
            try (Socket plain = new Socket(LOOPBACK, port)) {
                final OutputStream out = plain.getOutputStream();
                out.write("{\"type\":\"CLOSE_CONNECTION\"}\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                final var reader = new BufferedReader(
                        new InputStreamReader(plain.getInputStream(), StandardCharsets.UTF_8));
                line = reader.readLine();
            } catch (IOException expected) {
                line = null;
            }
            assertTrue(line == null || !line.contains("status"),
                    "plaintext client must not receive a valid JSON response, got: " + line);
            try (SSLSocket socket = (SSLSocket) trustAllClientContext().getSocketFactory().createSocket(LOOPBACK,
                    port)) {
                socket.startHandshake();
                assertTrue(socket.getSession().isValid());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void test_server_starts_and_listens_on_its_port() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        final int port = startServing(executor, null);
        try (Socket socket = new Socket(LOOPBACK, port)) {
            assertTrue(socket.isConnected());
        } catch (IOException e) {
            fail("Server did not start or listen on the specified port");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void test_serving_on_a_port_already_in_use_returns_false() throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor();
                ServerSocket taken = new ServerSocket(0, 1, InetAddress.getByName(LOOPBACK))) {
            final var server = new SocketServer(taken.getLocalPort(), LOOPBACK, null);
            assertFalse(executor.submit(server::serve).get(BIND_WAIT_MS, TimeUnit.MILLISECONDS));
        }
    }
}
