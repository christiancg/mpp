package org.ccg.mpp.simplejs.internal.temporal;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;

final class TemporalCursor {
    private final String source;
    private int pos;

    TemporalCursor(String source) {
        this.source = source;
    }

    boolean atEnd() {
        return pos >= source.length();
    }

    char peek() {
        return source.charAt(pos);
    }

    void advance() {
        pos++;
    }

    void expectDash() {
        if (atEnd() || peek() != '-') {
            throw new RangeErrorException("Invalid Temporal string: " + source);
        }
        advance();
    }

    int getPos() {
        return pos;
    }

    void setPos(int pos) {
        this.pos = pos;
    }

    String getSource() {
        return source;
    }
}
