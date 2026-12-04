package org.ccg.mpp.ops.debug;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.debug.DebugEvaluationException;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StalePauseException;

final class DebugCommand {
    private final OperationType type;
    private final Function<PausedRun, OperationResponse> inspection;
    private final ResumeCommand resume;
    private final CompletableFuture<OperationResponse> answer = new CompletableFuture<>();

    private DebugCommand(OperationType type, Function<PausedRun, OperationResponse> inspection, ResumeCommand resume) {
        this.type = type;
        this.inspection = inspection;
        this.resume = resume;
    }

    static DebugCommand inspect(OperationType type, Function<PausedRun, OperationResponse> inspection) {
        return new DebugCommand(type, inspection, null);
    }

    static DebugCommand resume(OperationType type, ResumeCommand resume) {
        return new DebugCommand(type, null, resume);
    }

    ResumeCommand runOn(PausedRun run) {
        if (resume != null) {
            answer.complete(OperationResponse.ok(type, "Resumed"));
            return resume;
        }
        try {
            answer.complete(inspection.apply(run));
        } catch (StalePauseException stale) {
            answer.complete(new OperationResponse(type, stale.getMessage(), ErrorCode.DEBUG_RUN_NOT_PAUSED));
        } catch (DebugEvaluationException failure) {
            answer.complete(new OperationResponse(type, failure.errorName() + ": " + failure.getMessage(),
                    ErrorCode.DEBUG_EVALUATION_FAILED));
        } catch (RuntimeException abort) {
            answer.complete(new OperationResponse(type, "The run ended while evaluating: " + abort.getMessage(),
                    ErrorCode.DEBUG_EVALUATION_FAILED));
            throw abort;
        }
        return null;
    }

    void abandon() {
        answer.complete(new OperationResponse(type, ErrorCode.DEBUG_RUN_NOT_PAUSED));
    }

    OperationResponse await(long timeoutMs) throws InterruptedException {
        try {
            return answer.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            return new OperationResponse(type, ErrorCode.DEBUG_RUN_NOT_PAUSED);
        }
    }
}
