package org.ccg.mpp.simplejs.internal.regex;

import static org.ccg.mpp.simplejs.internal.regex.RegexTables.DIGITS;
import static org.ccg.mpp.simplejs.internal.regex.RegexTables.WHITESPACE;
import static org.ccg.mpp.simplejs.internal.regex.RegexTables.WORD_CHARS;
import static org.ccg.mpp.simplejs.internal.regex.RegexTables.invalid;

abstract class CharacterClassParser extends EscapeReader {
    protected CharacterClassParser(String source, String flags) {
        super(source, flags);
    }

    protected CodePointSet parseClass() {
        setPos(getPos() + 1);
        final var negated = getPos() < getSource().length() && peek() == '^';
        if (negated) {
            setPos(getPos() + 1);
        }
        final var operand = new ClassOperand();
        while (getPos() < getSource().length() && peek() != ']') {
            appendClassRange(operand);
        }
        expect(']');
        final var widened = foldedSet(operand.getPoints());
        return negated ? widened.negate() : widened;
    }

    protected void appendClassRange(ClassOperand operand) {
        final var low = readClassAtom();
        if (getPos() + 1 < getSource().length() && peek() == '-' && getSource().charAt(getPos() + 1) != ']') {
            setPos(getPos() + 1);
            final var high = readClassAtom();
            if (low.isSet() || high.isSet()) {
                if (isUnicode()) {
                    throw invalid("invalid character class range");
                }
                operand.addPoints(CodePointSet.ofChar('-'));
                operand.addPoints(low.isSet() ? low.asSet() : CodePointSet.ofChar(low.codePoint()));
                operand.addPoints(high.isSet() ? high.asSet() : CodePointSet.ofChar(high.codePoint()));
                return;
            }
            if (low.codePoint() > high.codePoint()) {
                throw invalid("range out of order in character class");
            }
            operand.addPoints(CodePointSet.of(low.codePoint(), high.codePoint()));
            return;
        }
        operand.addPoints(low.isSet() ? low.asSet() : CodePointSet.ofChar(low.codePoint()));
    }

    protected record ClassAtom(int codePoint, CodePointSet asSet) {
        boolean isSet() {
            return asSet != null;
        }
    }

    protected ClassAtom readClassAtom() {
        final var c = peek();
        if (c != '\\') {
            final var cp = getSource().codePointAt(getPos());
            setPos(getPos() + Character.charCount(cp));
            return new ClassAtom(cp, null);
        }
        if (!has(1)) {
            throw invalid("\\ at end of pattern");
        }
        return switch (getSource().charAt(getPos() + 1)) {
            case 'd' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, DIGITS);
            }
            case 'D' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, foldedSet(DIGITS).negate());
            }
            case 'w' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, WORD_CHARS);
            }
            case 'W' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, foldedSet(WORD_CHARS).negate());
            }
            case 's' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, WHITESPACE);
            }
            case 'S' -> {
                setPos(getPos() + 2);
                yield new ClassAtom(0, foldedSet(WHITESPACE).negate());
            }
            case 'p', 'P' -> readClassProperty();
            default -> new ClassAtom(readCharacterEscape(true), null);
        };
    }

    protected ClassAtom readClassProperty() {
        final var kind = getSource().charAt(getPos() + 1);
        if (!isUnicode()) {
            setPos(getPos() + 2);
            return new ClassAtom(kind, null);
        }
        final var close = propertyBodyEnd(kind);
        final var body = getSource().substring(getPos() + 3, close);
        if (UnicodeProperty.StringProperties.has(body)) {
            throw invalid("property of strings '" + body + "' requires the v flag and may not be negated");
        }
        final var points = propertySet(body, kind == 'P');
        setPos(close + 1);
        return new ClassAtom(0, points);
    }

    protected CodePointSet propertySet(String body, boolean negated) {
        final var raw = UnicodeProperty.rawSet(UnicodeProperty.translate(body));
        if (!negated) {
            return raw;
        }
        return isUnicodeSets() ? foldedSet(raw).negate() : raw.negate();
    }
}
