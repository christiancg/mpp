package io.github.christiancg.mpp.client.files;

import io.github.christiancg.mpp.client.error.FileChangedException;
import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.FileReplies;
import io.github.christiancg.mpp.client.internal.FileRequestEncoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.node.ObjectNode;

public final class ProjectFiles {
    public static final int UPLOAD_CHUNK_BYTES = 4 * 1024 * 1024;
    public static final int READ_WINDOW_BYTES = 4 * 1024 * 1024;
    public static final int MAX_READ_RESTARTS = 3;
    private static final String ALPHANUMERICS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int UPLOAD_SUFFIX_LENGTH = 8;
    private static final String PARENT = "..";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ClientContext context;
    private final String project;

    public ProjectFiles(ClientContext context, String project) {
        this.context = context;
        this.project = project;
    }

    public FileWritten write(String path, byte[] content) {
        return write(path, content, FileWriteOptions.defaults());
    }

    public FileWritten write(String path, byte[] content, FileWriteOptions options) {
        Objects.requireNonNull(content, "content");
        final var reply = send(Operation.WRITE_FILE, FileRequestEncoder.write(project, path, content, options));
        return FileReplies.written(reply, path);
    }

    public FileWritten writeText(String path, String content) {
        return writeText(path, content, FileWriteOptions.defaults());
    }

    public FileWritten writeText(String path, String content, FileWriteOptions options) {
        Objects.requireNonNull(content, "content");
        final var reply = send(Operation.WRITE_FILE, FileRequestEncoder.writeText(project, path, content, options));
        return FileReplies.written(reply, path);
    }

    public FileWritten append(String path, byte[] content) {
        return write(path, content, FileWriteOptions.builder().mode(FileWriteMode.APPEND).build());
    }

    public FileWritten upload(String path, InputStream source) throws IOException {
        final var staging = stagingPathOf(path);
        try {
            var chunk = source.readNBytes(UPLOAD_CHUNK_BYTES);
            write(staging, chunk, FileWriteOptions.builder().mode(FileWriteMode.CREATE).build());
            long size = chunk.length;
            while ((chunk = source.readNBytes(UPLOAD_CHUNK_BYTES)).length > 0) {
                append(staging, chunk);
                size += chunk.length;
            }
            final var moved = move(staging, path, true);
            return new FileWritten(moved.path(), moved.version(), size);
        } catch (IOException | RuntimeException e) {
            discardStaging(staging, e);
            throw e;
        }
    }

    public byte[] read(String path) {
        for (var attempt = 0; attempt <= MAX_READ_RESTARTS; attempt++) {
            final var buffer = new ByteArrayOutputStream();
            if (readWindows(path, buffer::writeBytes)) {
                return buffer.toByteArray();
            }
        }
        throw new FileChangedException(path, MAX_READ_RESTARTS + 1);
    }

    public String readText(String path) {
        return new String(read(path), StandardCharsets.UTF_8);
    }

    public FileRange readRange(String path, long offset, int length) {
        return range(path, offset, length, FileRequestEncoder.BASE64);
    }

    public FileRange readTextRange(String path, long offset, int length) {
        return range(path, offset, length, FileRequestEncoder.UTF8);
    }

    public long download(String path, OutputStream target) throws IOException {
        final var written = new long[1];
        final boolean complete = readWindows(path, window -> {
            target.write(window);
            written[0] += window.length;
        });
        if (!complete) {
            throw new FileChangedException(path, 1);
        }
        return written[0];
    }

    public FileInfo stat(String path) {
        return FileReplies.info(send(Operation.STAT_FILE, FileRequestEncoder.stat(project, path)), path);
    }

    public Iterable<FileInfo> list(String path) {
        return list(path, FileListOptions.defaults());
    }

    public Iterable<FileInfo> list(String path, FileListOptions options) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(options, "options");
        return () -> new Pages(path, options);
    }

    public long delete(String path) {
        return delete(path, false);
    }

    public long delete(String path, boolean recursive) {
        final var reply = send(Operation.DELETE_FILE, FileRequestEncoder.delete(project, path, recursive));
        return reply.path("deletedCount").asLong(0);
    }

    public FileMoved move(String from, String to) {
        return move(from, to, false);
    }

    public FileMoved move(String from, String to, boolean overwrite) {
        final var reply = send(Operation.MOVE_FILE, FileRequestEncoder.move(project, from, to, overwrite));
        return FileReplies.moved(reply, to);
    }

    public DirectoryCreated makeDirectory(String path) {
        final var reply = send(Operation.MAKE_DIRECTORY, FileRequestEncoder.makeDirectory(project, path));
        return FileReplies.directory(reply, path);
    }

    public DirectoryUploadResult uploadDirectory(Path local, String remote) throws IOException {
        return uploadDirectory(local, remote, DirectoryUploadOptions.defaults());
    }

    public DirectoryUploadResult uploadDirectory(Path local, String remote, DirectoryUploadOptions options)
            throws IOException {
        Objects.requireNonNull(local, "local");
        Objects.requireNonNull(remote, "remote");
        Objects.requireNonNull(options, "options");
        final var tree = LocalTree.of(local);
        final var root = directoryOf(remote);
        makeDirectory(root);
        for (final var directory : tree.directories()) {
            makeDirectory(childOf(root, directory));
        }
        for (final var file : tree.files().entrySet()) {
            try (var source = Files.newInputStream(file.getValue())) {
                upload(childOf(root, file.getKey()), source);
            }
        }
        final long deleted = options.deleteExtra() ? deleteExtras(root, tree) : 0;
        return new DirectoryUploadResult(tree.files().size(), deleted);
    }

    private long deleteExtras(String root, LocalTree tree) {
        final var base = childOf(root, "");
        final var extras = new ArrayList<FileInfo>();
        for (final var entry : list(root, FileListOptions.builder().recursive(true).build())) {
            if (entry.path().startsWith(base) && !tree.holds(entry.path().substring(base.length()))) {
                extras.add(entry);
            }
        }
        final var deletedDirectories = new HashSet<String>();
        long deleted = 0;
        for (final var extra : extras) {
            if (isUnderAny(extra.path(), deletedDirectories)) {
                continue;
            }
            final var isDirectory = extra.kind() == FileKind.DIRECTORY;
            deleted += delete(extra.path(), isDirectory);
            if (isDirectory) {
                deletedDirectories.add(extra.path());
            }
        }
        return deleted;
    }

    private static boolean isUnderAny(String path, Set<String> directories) {
        for (var slash = path.lastIndexOf('/'); slash > 0; slash = path.lastIndexOf('/', slash - 1)) {
            if (directories.contains(path.substring(0, slash))) {
                return true;
            }
        }
        return false;
    }

    private static String directoryOf(String remote) {
        final var segments = new ArrayDeque<String>();
        for (final var segment : remote.split("/")) {
            if (PARENT.equals(segment) && !segments.isEmpty() && !PARENT.equals(segments.getLast())) {
                segments.removeLast();
            } else if (!segment.isEmpty() && !".".equals(segment)) {
                segments.add(segment);
            }
        }
        return "/" + String.join("/", segments);
    }

    private static String childOf(String directory, String relative) {
        return "/".equals(directory) ? "/" + relative : directory + "/" + relative;
    }

    private FileRange range(String path, long offset, int length, String encoding) {
        if (offset < 0 || length < 1) {
            throw new IllegalArgumentException("offset must be >= 0 and length >= 1: " + offset + ", " + length);
        }
        final var reply = send(Operation.READ_FILE, FileRequestEncoder.read(project, path, offset, length, encoding));
        return FileReplies.range(reply, path);
    }

    private <E extends Exception> boolean readWindows(String path, WindowSink<E> sink) throws E {
        long offset = 0;
        String version = null;
        while (true) {
            final var reply = send(Operation.READ_FILE,
                    FileRequestEncoder.read(project, path, offset, READ_WINDOW_BYTES, FileRequestEncoder.BASE64));
            final var windowVersion = FileReplies.versionOf(reply);
            if (version != null && !version.equals(windowVersion)) {
                return false;
            }
            version = windowVersion;
            final var window = FileRequestEncoder.contentOf(reply);
            sink.accept(window);
            offset += window.length;
            if (window.length == 0 || reply.path("eof").asBoolean(true)) {
                return true;
            }
        }
    }

    private void discardStaging(String staging, Exception failure) {
        try {
            delete(staging);
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    private ObjectNode send(Operation operation, ObjectNode request) {
        return context.channel().send(operation, request);
    }

    static String stagingPathOf(String path) {
        Objects.requireNonNull(path, "path");
        var trimmed = path;
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        final var slash = trimmed.lastIndexOf('/');
        final var name = trimmed.substring(slash + 1);
        if (name.isEmpty()) {
            throw new IllegalArgumentException("an upload needs a file path, not " + path);
        }
        final var suffix = new StringBuilder(UPLOAD_SUFFIX_LENGTH);
        for (var i = 0; i < UPLOAD_SUFFIX_LENGTH; i++) {
            suffix.append(ALPHANUMERICS.charAt(RANDOM.nextInt(ALPHANUMERICS.length())));
        }
        return trimmed.substring(0, slash + 1) + "." + name + ".upload-" + suffix;
    }

    @FunctionalInterface
    private interface WindowSink<E extends Exception> {
        void accept(byte[] window) throws E;
    }

    private final class Pages implements Iterator<FileInfo> {
        private final String path;
        private final FileListOptions options;
        private Iterator<FileInfo> page;
        private String after;
        private boolean exhausted;

        private Pages(String path, FileListOptions options) {
            this.path = path;
            this.options = options;
            this.after = options.after().orElse(null);
        }

        @Override
        public boolean hasNext() {
            while ((page == null || !page.hasNext()) && !exhausted) {
                final var reply = send(Operation.LIST_FILES, FileRequestEncoder.list(project, path, options, after));
                page = FileReplies.entries(reply).iterator();
                final var next = FileReplies.next(reply).orElse(null);
                exhausted = next == null || next.equals(after);
                after = next;
            }
            return page != null && page.hasNext();
        }

        @Override
        public FileInfo next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return page.next();
        }
    }
}
