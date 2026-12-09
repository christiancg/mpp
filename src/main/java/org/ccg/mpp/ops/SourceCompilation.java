package org.ccg.mpp.ops;

import java.nio.charset.StandardCharsets;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.CompiledScript;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.UnexpectedCharacterException;
import org.ccg.mpp.simplejs.exceptions.UnexpectedEndOfInputException;
import org.ccg.mpp.simplejs.exceptions.UnexpectedTokenException;
import org.ccg.mpp.simplejs.exceptions.UnterminatedCommentException;
import org.ccg.mpp.simplejs.exceptions.UnterminatedRegexException;
import org.ccg.mpp.simplejs.exceptions.UnterminatedStringException;
import org.ccg.mpp.simplejs.exceptions.UnterminatedTemplateException;

public final class SourceCompilation {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final Configuration configuration = Configuration.getInstance();

    private SourceCompilation() {
    }

    public record Outcome(CompiledScript compiled, OperationResponse refusal) {
    }

    public static Outcome compile(OperationType type, String source) {
        if (source.getBytes(StandardCharsets.UTF_8).length > configuration.getScriptMaxSourceBytes()) {
            return refused(new OperationResponse(type, ErrorCode.SCRIPT_TOO_LARGE));
        }
        try {
            return new Outcome(simpleJs.compile(source, false), null);
        } catch (SimpleJsRuntimeException | UnexpectedTokenException | UnexpectedEndOfInputException
                | UnexpectedCharacterException | UnterminatedStringException | UnterminatedTemplateException
                | UnterminatedCommentException | UnterminatedRegexException parseFailure) {
            return refused(unparsable(type, parseFailure.getMessage()));
        } catch (StackOverflowError tooDeep) {
            return refused(unparsable(type, CompiledScriptCache.NESTING_TOO_DEEP));
        }
    }

    private static OperationResponse unparsable(OperationType type, String reason) {
        return new OperationResponse(type, ErrorCode.INVALID_PROCEDURE.getDefaultMessage() + ": " + reason,
                ErrorCode.INVALID_PROCEDURE);
    }

    private static Outcome refused(OperationResponse refusal) {
        return new Outcome(null, refusal);
    }
}
