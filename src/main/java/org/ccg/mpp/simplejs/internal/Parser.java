package org.ccg.mpp.simplejs.internal;

import java.util.List;
import org.ccg.mpp.simplejs.elements.JsBaseElement;
import org.ccg.mpp.simplejs.internal.parser.ParserProductions;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.Program;

public final class Parser {
    private Parser() {
    }

    public static Program parse(List<JsBaseElement> tokens) {
        return new ParserProductions(null, tokens, null, null, false).parseProgram();
    }

    public static Program parse(Lexer.LexResult lexed) {
        return parse(lexed, false);
    }

    public static Program parse(Lexer.LexResult lexed, boolean strictScriptGoal) {
        return new ParserProductions(lexed.source(), lexed.tokens(), lexed.positions(), lexed.newlineBefore(),
                strictScriptGoal).parseProgram();
    }

    public static int[] statementLines(Lexer.LexResult lexed) {
        return new ParserProductions(lexed.source(), lexed.tokens(), lexed.positions(), lexed.newlineBefore(), false)
                .parseStatementLines();
    }

    public static Expression parseExpression(Lexer.LexResult lexed) {
        return new ParserProductions(lexed.source(), lexed.tokens(), lexed.positions(), lexed.newlineBefore(), false)
                .parseLoneExpression();
    }

    public static Program parseWithoutSourceText(Lexer.LexResult lexed, boolean strictScriptGoal) {
        return new ParserProductions(null, lexed.tokens(), lexed.positions(), lexed.newlineBefore(), strictScriptGoal)
                .parseProgram();
    }

}
