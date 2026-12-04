package org.ccg.mpp.simplejs.debug;

import java.util.Arrays;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;

public final class StatementLines {
    private final int[] lines;

    private StatementLines(int[] lines) {
        this.lines = lines;
    }

    public static StatementLines of(String source) {
        return new StatementLines(Parser.statementLines(Lexer.lexWithPositions(source)));
    }

    public int snap(int requestedLine) {
        final var found = Arrays.binarySearch(lines, requestedLine);
        if (found >= 0) {
            return lines[found];
        }
        final var insertion = -found - 1;
        return insertion < lines.length ? lines[insertion] : -1;
    }
}
