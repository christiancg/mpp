package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.function.LongConsumer;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.FileEncoding;
import org.ccg.mpp.data.FileKind;
import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.DeleteFileRequest;
import org.ccg.mpp.ops.req.ListFilesRequest;
import org.ccg.mpp.ops.req.MakeDirectoryRequest;
import org.ccg.mpp.ops.req.MoveFileRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.ReadFileRequest;
import org.ccg.mpp.ops.req.StatFileRequest;
import org.ccg.mpp.ops.req.WriteFileRequest;
import org.ccg.mpp.ops.resp.FileInfo;
import org.ccg.mpp.ops.resp.ListFilesResponse;
import org.ccg.mpp.ops.resp.MakeDirectoryResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ReadFileResponse;
import org.ccg.mpp.ops.resp.StatFileResponse;

public final class EnforcingFileAccess implements FileAccess {
    static final int READ_RESTARTS = 3;
    static final long ENVELOPE_BYTES = 4096;
    private static final int BASE64_GROUP_BYTES = 3;
    private static final int BASE64_GROUP_CHARS = 4;
    private static final String UPLOAD_MARKER = ".upload-";
    private static final int UPLOAD_SUFFIX_BYTES = 4;
    private static final String SEPARATOR = "/";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private final Configuration configuration = Configuration.getInstance();

    private final ScriptRequestDispatch requests;
    private final String project;

    EnforcingFileAccess(ScriptRequestDispatch requests) {
        this.requests = requests;
        this.project = requests.scopedProject();
    }

    @Override
    public FileRead read(String path, LongConsumer chargeWindow) {
        for (var attempt = 0; attempt <= READ_RESTARTS; attempt++) {
            final var whole = readOnce(path, chargeWindow);
            if (whole != null) {
                return whole;
            }
        }
        throw new FileAccessException("EBUSY", ErrorCode.FILE_VERSION_CONFLICT.getCode(),
                "The file kept changing while it was read");
    }

    private FileRead readOnce(String path, LongConsumer chargeWindow) {
        final var content = new ByteArrayOutputStream();
        String version = null;
        while (true) {
            final var request = new ReadFileRequest(project);
            request.setPath(path);
            request.setOffset(content.size());
            request.setEncoding(FileEncoding.BASE64);
            final var window = (ReadFileResponse) send(request);
            if (version != null && !version.equals(window.getVersion())) {
                return null;
            }
            version = window.getVersion();
            final var bytes = Base64.getDecoder().decode(window.getContent());
            chargeWindow.accept(bytes.length);
            content.writeBytes(bytes);
            if (window.isEof()) {
                return new FileRead(content.toByteArray(), version, window.getSize());
            }
            if (bytes.length == 0) {
                throw new FileAccessException("EIO", null, "The read stopped before the end of the file");
            }
        }
    }

    @Override
    public void write(String path, byte[] content, FileWriteMode mode) {
        final var maxFileSize = configuration.sizeValue(ConfigKey.FILES_MAX_FILE_SIZE);
        if (content.length > maxFileSize) {
            throw new FileAccessException("EFBIG", ErrorCode.FILE_TOO_LARGE.getCode(),
                    "The content is larger than filesMaxFileSize (" + maxFileSize + " bytes)");
        }
        final var chunk = chunkBytes();
        if (content.length <= chunk) {
            writeOnce(path, content, mode);
        } else if (mode == FileWriteMode.APPEND) {
            appendChunks(path, content, 0, chunk);
        } else {
            writeThroughSibling(path, content, mode, chunk);
        }
    }

    int chunkBytes() {
        final var available = configuration.sizeValue(ConfigKey.MAX_REQUEST_SIZE) - ENVELOPE_BYTES;
        final var groups = Math.max(1L, available / BASE64_GROUP_CHARS);
        return (int) Math.min(groups * BASE64_GROUP_BYTES, Integer.MAX_VALUE - BASE64_GROUP_BYTES);
    }

    private void writeThroughSibling(String path, byte[] content, FileWriteMode mode, int chunk) {
        final var sibling = uploadSibling(path);
        var moved = false;
        try {
            writeOnce(sibling, Arrays.copyOfRange(content, 0, chunk), FileWriteMode.CREATE);
            appendChunks(sibling, content, chunk, chunk);
            move(sibling, path, mode == FileWriteMode.REPLACE);
            moved = true;
        } finally {
            if (!moved) {
                deleteQuietly(sibling);
            }
        }
    }

    private void appendChunks(String path, byte[] content, int from, int chunk) {
        for (var offset = from; offset < content.length; offset += chunk) {
            writeOnce(path, Arrays.copyOfRange(content, offset, Math.min(content.length, offset + chunk)),
                    FileWriteMode.APPEND);
        }
    }

    static String uploadSibling(String path) {
        final var slash = path.lastIndexOf(SEPARATOR);
        final var folder = path.substring(0, slash + 1);
        final var name = path.substring(slash + 1);
        final var suffix = UPLOAD_MARKER + HEX.formatHex(randomBytes());
        final var room = Globals.FILE_SEGMENT_MAX_CHARS - suffix.length() - 1;
        return folder + "." + (name.length() > room ? name.substring(0, room) : name) + suffix;
    }

    private static byte[] randomBytes() {
        final var bytes = new byte[UPLOAD_SUFFIX_BYTES];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private void deleteQuietly(String path) {
        try {
            delete(path, false);
        } catch (RuntimeException ignored) {
        }
    }

    private void writeOnce(String path, byte[] content, FileWriteMode mode) {
        final var request = new WriteFileRequest(project);
        request.setPath(path);
        request.setRawContent(content);
        request.setMode(mode);
        request.setCreateParents(false);
        send(request);
    }

    @Override
    public FileStat stat(String path) {
        final var request = new StatFileRequest(project);
        request.setPath(path);
        final var response = requests.send(request, null, this::refused);
        if (ErrorCode.FILE_NOT_FOUND.getCode().equals(response.getErrorCode())) {
            return null;
        }
        final var info = (StatFileResponse) requireOk(response);
        return new FileStat(info.getPath(), FileKind.valueOf(info.getKind()), info.getSize(), info.getModifiedAt());
    }

    @Override
    public List<FileStat> list(String path, boolean recursive) {
        final var entries = new ArrayList<FileStat>();
        String after = null;
        do {
            final var request = new ListFilesRequest(project);
            request.setPath(path);
            request.setRecursive(recursive);
            request.setAfter(after);
            final var page = (ListFilesResponse) send(request);
            for (final var entry : page.getEntries()) {
                entries.add(statOf(entry));
            }
            after = page.getNext();
        } while (after != null);
        return entries;
    }

    private static FileStat statOf(FileInfo info) {
        return new FileStat(info.getPath(), FileKind.valueOf(info.getKind()), info.getSize(), info.getModifiedAt());
    }

    @Override
    public int makeDirectory(String path, boolean recursive) {
        final var request = new MakeDirectoryRequest(project);
        request.setPath(path);
        request.setRecursive(recursive);
        return ((MakeDirectoryResponse) send(request)).getCreated();
    }

    @Override
    public void delete(String path, boolean recursive) {
        final var request = new DeleteFileRequest(project);
        request.setPath(path);
        request.setRecursive(recursive);
        send(request);
    }

    @Override
    public void move(String from, String to, boolean overwrite) {
        final var request = new MoveFileRequest(project);
        request.setFrom(from);
        request.setTo(to);
        request.setOverwrite(overwrite);
        request.setCreateParents(false);
        send(request);
    }

    @Override
    public boolean permits(String path, boolean write) {
        final OperationRequest request;
        if (write) {
            final var writeRequest = new WriteFileRequest(project);
            writeRequest.setPath(path);
            request = writeRequest;
        } else {
            final var readRequest = new ReadFileRequest(project);
            readRequest.setPath(path);
            request = readRequest;
        }
        try {
            requests.requirePermitted(request);
            return true;
        } catch (ScriptRequestRefusal refusal) {
            return false;
        }
    }

    private OperationResponse send(OperationRequest request) {
        return requireOk(requests.send(request, null, this::refused));
    }

    private static OperationResponse requireOk(OperationResponse response) {
        if (response.getStatus() != OperationStatus.OK) {
            throw new FileAccessException(null, response.getErrorCode(), response.getMessage());
        }
        return response;
    }

    private FileAccessException refused(ScriptRequestRefusal refusal) {
        final var systemCode = switch (refusal.reason()) {
            case FORBIDDEN, UNKNOWN_USER, OUT_OF_SCOPE -> "EACCES";
            case INVALID -> null;
            case SCHEMA, UNREADABLE_REPLY -> "EIO";
        };
        return new FileAccessException(systemCode, refusal.errorCode(), refusal.getMessage());
    }
}
