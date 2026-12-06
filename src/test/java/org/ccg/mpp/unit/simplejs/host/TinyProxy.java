package org.ccg.mpp.unit.simplejs.host;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class TinyProxy implements AutoCloseable {
    private final ServerSocket server;
    private final List<String> requestLines = new CopyOnWriteArrayList<>();

    public TinyProxy() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public List<String> requestLines() {
        return requestLines;
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                final var client = server.accept();
                Thread.ofVirtual().start(() -> serve(client));
            } catch (IOException closed) {
                return;
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            final var in = client.getInputStream();
            final var out = client.getOutputStream();
            final var head = readHead(in);
            final var requestLine = head.substring(0, head.indexOf("\r\n"));
            requestLines.add(requestLine);
            if (requestLine.startsWith("CONNECT ")) {
                tunnel(requestLine.split(" ")[1], in, out);
                return;
            }
            final var body = ("via proxy: " + requestLine).getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " + body.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (IOException ignored) {
        }
    }

    private static void tunnel(String target, InputStream in, OutputStream out) throws IOException {
        final var colon = target.lastIndexOf(':');
        try (var upstream = new Socket(target.substring(0, colon), Integer.parseInt(target.substring(colon + 1)))) {
            out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final var upload = Thread.ofVirtual().start(() -> pump(in, upstream));
            pump(upstream.getInputStream(), out);
            upload.interrupt();
        }
    }

    private static void pump(InputStream from, Socket to) {
        try {
            pump(from, to.getOutputStream());
        } catch (IOException ignored) {
        }
    }

    private static void pump(InputStream from, OutputStream to) {
        final var chunk = new byte[8192];
        try {
            var read = from.read(chunk);
            while (read >= 0) {
                to.write(chunk, 0, read);
                to.flush();
                read = from.read(chunk);
            }
        } catch (IOException ignored) {
        }
    }

    private static String readHead(InputStream in) throws IOException {
        final var head = new ByteArrayOutputStream();
        var matched = 0;
        while (matched < 4) {
            final var b = in.read();
            if (b < 0) {
                throw new IOException("closed before the request head ended");
            }
            head.write(b);
            final var expected = (matched & 1) == 0 ? '\r' : '\n';
            matched = b == expected ? matched + 1 : b == '\r' ? 1 : 0;
        }
        return head.toString(StandardCharsets.US_ASCII);
    }
}
