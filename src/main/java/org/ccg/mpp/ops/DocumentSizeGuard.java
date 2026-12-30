package org.ccg.mpp.ops;

import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ops.resp.OperationResponse;

// maxDocumentBytes is enforced on every write path, transactional or not - one error for one condition.
public final class DocumentSizeGuard {
    private static final Configuration configuration = Configuration.getInstance();
    private static final long MAX_UTF8_BYTES_PER_CHAR = 3L;

    private DocumentSizeGuard() {
    }

    public static OperationResponse check(DbEntry entry, OperationType type) {
        return checkSize(entry.byteSize(), type);
    }

    public static boolean exceedsMaxDocumentBytes(CharSequence text) {
        final long maxDocumentBytes = configuration.getMaxDocumentBytes();
        return (long) text.length() * MAX_UTF8_BYTES_PER_CHAR > maxDocumentBytes && utf8Length(text) > maxDocumentBytes;
    }

    public static boolean exceedsMaxDocumentBytes(long byteCount) {
        return byteCount > configuration.getMaxDocumentBytes();
    }

    public static long utf8Length(CharSequence text) {
        var bytes = 0L;
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    private static OperationResponse checkSize(int size, OperationType type) {
        final var maxDocumentBytes = configuration.getMaxDocumentBytes();
        if (size <= maxDocumentBytes) {
            return null;
        }
        return new OperationResponse(type, "Document size of " + size + " bytes exceeds the maximum allowed size of "
                + maxDocumentBytes + " bytes", ErrorCode.DOCUMENT_TOO_LARGE);
    }
}
