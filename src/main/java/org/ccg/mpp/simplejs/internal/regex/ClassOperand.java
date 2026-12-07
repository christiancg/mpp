package org.ccg.mpp.simplejs.internal.regex;

import java.util.ArrayList;
import java.util.List;

final class ClassOperand {
    private CodePointSet points = CodePointSet.EMPTY;
    private final List<String> strings = new ArrayList<>();

    public boolean isEmpty() {
        return points.isEmpty() && strings.isEmpty();
    }

    public void addPoints(CodePointSet set) {
        points = points.union(set);
    }

    public void addString(String text) {
        if (text.codePointCount(0, text.length()) == 1) {
            addPoints(CodePointSet.ofChar(text.codePointAt(0)));
        } else {
            strings.add(text);
        }
    }

    public void merge(ClassOperand other) {
        addPoints(other.points);
        strings.addAll(other.strings);
    }

    CodePointSet getPoints() {
        return points;
    }

    void setPoints(CodePointSet points) {
        this.points = points;
    }

    List<String> getStrings() {
        return strings;
    }
}
