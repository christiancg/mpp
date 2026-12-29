package org.ccg.mpp.ops;

import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ops.resp.OperationResponse;

// maxDocumentSize is enforced on every write path, transactional or not - one error for one condition.
public final class DocumentSizeGuard {
    private static final Configuration configuration = Configuration.getInstance();
    private static final long MAX_UTF8_BYTES_PER_CHAR = 3L;

    private DocumentSizeGuard() {
    }

    public static OperationResponse check(DbEntry entry, OperationType type) {
        return checkSize(entry.byteSize(), type);
    }

    public static boolean exceedsMaxDocumentSize(CharSequence text) {
        final long maxDocumentSize = configuration.getMaxDocumentSize();
        return (long) text.length() * MAX_UTF8_BYTES_PER_CHAR > maxDocumentSize && utf8Length(text) > maxDocumentSize;
    }

    public static boolean exceedsMaxDocumentSize(long byteCount) {
        return byteCount > configuration.getMaxDocumentSize();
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
        final var maxDocumentSize = configuration.getMaxDocumentSize();
        if (size <= maxDocumentSize) {
            return null;
        }
        return new OperationResponse(type,
                "Document size of " + size + " bytes exceeds the maximum allowed size of " + maxDocumentSize + " bytes",
                ErrorCode.DOCUMENT_TOO_LARGE);
    }
}
