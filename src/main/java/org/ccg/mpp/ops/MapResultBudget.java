package org.ccg.mpp.ops;

final class MapResultBudget {
    private final PipelineContext context;
    private long bytes;

    MapResultBudget(PipelineContext context) {
        this.context = context;
    }

    void charge(CharSequence text) {
        charge(DocumentSizeGuard.utf8Length(text));
    }

    void charge(long addedBytes) {
        bytes += addedBytes;
        if (DocumentSizeGuard.exceedsMaxDocumentBytes(bytes)) {
            throw new AggregateLimitException(ErrorCode.MAP_RESULT_TOO_LARGE);
        }
        if (context != null) {
            context.chargeResult(addedBytes);
        }
    }
}
