package org.ccg.mpp.simplejs.internal.regex;

import static org.ccg.mpp.simplejs.internal.regex.RegexTables.invalid;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

abstract class RegexCursor {
    private final String source;
    private final boolean unicode;
    private final boolean unicodeSets;
    private boolean ignoreCase;
    private boolean multiline;
    private boolean dotAll;
    private final Map<String, List<Integer>> aliases = new LinkedHashMap<>();
    private int totalGroups;
    private int groupCounter;
    private int pos;

    protected RegexCursor(String source, String flags) {
        this.source = source;
        this.unicodeSets = flags.indexOf('v') >= 0;
        this.unicode = flags.indexOf('u') >= 0 || unicodeSets;
        this.ignoreCase = flags.indexOf('i') >= 0;
        this.multiline = flags.indexOf('m') >= 0;
        this.dotAll = flags.indexOf('s') >= 0;
    }

    protected char peek() {
        return source.charAt(pos);
    }

    protected boolean has(int offset) {
        return pos + offset < source.length();
    }

    protected boolean startsWith(String prefix) {
        return source.startsWith(prefix, pos);
    }

    protected CodePointSet foldedSet(CodePointSet raw) {
        return ignoreCase ? CaseFold.widen(raw, unicode) : raw;
    }

    protected void expect(char expected) {
        if (pos >= source.length() || peek() != expected) {
            throw invalid("expected '" + expected + "'");
        }
        pos++;
    }

    Map<String, List<Integer>> getAliases() {
        return aliases;
    }

    boolean isDotAll() {
        return dotAll;
    }

    void setDotAll(boolean dotAll) {
        this.dotAll = dotAll;
    }

    boolean isIgnoreCase() {
        return ignoreCase;
    }

    void setIgnoreCase(boolean ignoreCase) {
        this.ignoreCase = ignoreCase;
    }

    boolean isMultiline() {
        return multiline;
    }

    void setMultiline(boolean multiline) {
        this.multiline = multiline;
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

    int getTotalGroups() {
        return totalGroups;
    }

    void setTotalGroups(int totalGroups) {
        this.totalGroups = totalGroups;
    }

    boolean isUnicode() {
        return unicode;
    }

    boolean isUnicodeSets() {
        return unicodeSets;
    }

    int nextGroupNumber() {
        return ++groupCounter;
    }
}
