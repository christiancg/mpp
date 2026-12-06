package org.ccg.mpp.simplejs.internal.regex;

import static org.ccg.mpp.simplejs.internal.regex.RegexTables.RESERVED_DOUBLE_PUNCTUATORS;
import static org.ccg.mpp.simplejs.internal.regex.RegexTables.SET_SYNTAX_CHARACTERS;
import static org.ccg.mpp.simplejs.internal.regex.RegexTables.invalid;

import java.util.ArrayList;

abstract class SetClassParser extends CharacterClassParser {
    protected SetClassParser(String source, String flags) {
        super(source, flags);
    }

    protected RxNode parseSetClass() {
        final var operand = parseSetOperand();
        return operand.getStrings().isEmpty()
                ? new RxNode.CharClass(operand.getPoints())
                : alternationOfStrings(operand.getStrings(), operand.getPoints());
    }

    protected ClassOperand parseSetOperand() {
        setPos(getPos() + 1);
        final var negated = getPos() < getSource().length() && peek() == '^';
        if (negated) {
            setPos(getPos() + 1);
        }
        final var operands = new ArrayList<ClassOperand>();
        var operator = "";
        var current = new ClassOperand();
        while (getPos() < getSource().length() && peek() != ']') {
            if (startsWith("&&") || startsWith("--")) {
                if (current.isEmpty()) {
                    throw invalid("invalid set operation");
                }
                final var thisOp = getSource().substring(getPos(), getPos() + 2);
                if (!operator.isEmpty() && !operator.equals(thisOp)) {
                    throw invalid("cannot mix set operators in a character class");
                }
                operator = thisOp;
                operands.add(current);
                current = new ClassOperand();
                setPos(getPos() + 2);
                continue;
            }
            appendSetMember(current);
        }
        expect(']');
        if (!operator.isEmpty() && current.isEmpty()) {
            throw invalid("invalid set operation");
        }
        operands.add(current);
        return finish(negated, combine(operator, operands));
    }

    protected ClassOperand finish(boolean negated, ClassOperand combined) {
        if (negated && !combined.getStrings().isEmpty()) {
            throw invalid("a negated class may not contain strings");
        }
        final var widened = new ClassOperand();
        widened.setPoints(foldedSet(combined.getPoints()));
        widened.getStrings().addAll(combined.getStrings());
        if (!negated) {
            return widened;
        }
        final var flipped = new ClassOperand();
        flipped.setPoints(widened.getPoints().negate());
        return flipped;
    }

    protected void appendSetMember(ClassOperand target) {
        final var c = peek();
        if (c == '[') {
            target.merge(parseSetOperand());
            return;
        }
        if (c == '\\' && has(1) && getSource().charAt(getPos() + 1) == 'q') {
            readStringAlternatives(target);
            return;
        }
        if (c == '\\' && has(1) && (getSource().charAt(getPos() + 1) == 'p' || getSource().charAt(getPos() + 1) == 'P')
                && stringProperty(target)) {
            return;
        }
        if (c == '\\') {
            final var atom = readClassAtom();
            appendSetRange(target, atom);
            return;
        }
        if (SET_SYNTAX_CHARACTERS.indexOf(c) >= 0) {
            throw invalid("'" + c + "' must be escaped in a unicodeSets character class");
        }
        if (has(1) && getSource().charAt(getPos() + 1) == c && RESERVED_DOUBLE_PUNCTUATORS.indexOf(c) >= 0) {
            throw invalid("reserved double punctuator '" + c + c + "'");
        }
        final var cp = getSource().codePointAt(getPos());
        setPos(getPos() + Character.charCount(cp));
        appendSetRange(target, new ClassAtom(cp, null));
    }

    protected boolean stringProperty(ClassOperand target) {
        final var kind = getSource().charAt(getPos() + 1);
        final var body = getSource().substring(getPos() + 3, propertyBodyEnd(kind));
        if (!UnicodeProperty.StringProperties.has(body)) {
            return false;
        }
        if (kind == 'P') {
            throw invalid("property of strings '" + body + "' requires the v flag and may not be negated");
        }
        setPos(getPos() + (4 + body.length()));
        for (final var sequence : UnicodeProperty.StringProperties.get(body)) {
            target.addString(sequence);
        }
        if (getPos() + 1 < getSource().length() && peek() == '-' && getSource().charAt(getPos() + 1) != ']'
                && !startsWith("--")) {
            throw invalid("invalid character class range");
        }
        return true;
    }

    protected void appendSetRange(ClassOperand target, ClassAtom low) {
        if (getPos() + 1 < getSource().length() && peek() == '-' && getSource().charAt(getPos() + 1) != ']'
                && !startsWith("--")) {
            setPos(getPos() + 1);
            final var high = readClassAtom();
            if (low.isSet() || high.isSet()) {
                throw invalid("invalid character class range");
            }
            if (low.codePoint() > high.codePoint()) {
                throw invalid("range out of order in character class");
            }
            target.addPoints(CodePointSet.of(low.codePoint(), high.codePoint()));
            return;
        }
        target.addPoints(low.isSet() ? low.asSet() : CodePointSet.ofChar(low.codePoint()));
    }

    protected void readStringAlternatives(ClassOperand target) {
        if (!has(2) || getSource().charAt(getPos() + 2) != '{') {
            throw invalid("\\q must be followed by '{'");
        }
        setPos(getPos() + 3);
        var current = new StringBuilder();
        while (getPos() < getSource().length() && peek() != '}') {
            if (peek() == '|') {
                target.addString(current.toString());
                current = new StringBuilder();
                setPos(getPos() + 1);
                continue;
            }
            current.appendCodePoint(readSetCharacter());
        }
        if (getPos() >= getSource().length()) {
            throw invalid("unterminated \\q{ string literal");
        }
        setPos(getPos() + 1);
        target.addString(current.toString());
    }

    protected int readSetCharacter() {
        if (peek() != '\\') {
            final var cp = getSource().codePointAt(getPos());
            setPos(getPos() + Character.charCount(cp));
            return cp;
        }
        if (!has(1)) {
            throw invalid("\\ at end of pattern");
        }
        final var c = getSource().charAt(getPos() + 1);
        return switch (c) {
            case 'n' -> {
                setPos(getPos() + 2);
                yield '\n';
            }
            case 'r' -> {
                setPos(getPos() + 2);
                yield '\r';
            }
            case 't' -> {
                setPos(getPos() + 2);
                yield '\t';
            }
            case 'f' -> {
                setPos(getPos() + 2);
                yield '\f';
            }
            case 'v' -> {
                setPos(getPos() + 2);
                yield 0x0B;
            }
            case 'b' -> {
                setPos(getPos() + 2);
                yield 0x08;
            }
            case '0' -> {
                setPos(getPos() + 2);
                yield 0;
            }
            case 'x' -> {
                if (hexRun(getPos() + 2, 2) != 2) {
                    throw invalid("invalid hexadecimal escape");
                }
                final var value = Integer.parseInt(getSource().substring(getPos() + 2, getPos() + 4), 16);
                setPos(getPos() + 4);
                yield value;
            }
            case 'u' -> readUnicodeCodePoint();
            case 'c' -> {
                if (!has(2) || !Character.isLetter(getSource().charAt(getPos() + 2))) {
                    throw invalid("invalid control escape");
                }
                final var value = getSource().charAt(getPos() + 2) % 32;
                setPos(getPos() + 3);
                yield value;
            }
            default -> {
                if (SET_SYNTAX_CHARACTERS.indexOf(c) < 0 && RESERVED_DOUBLE_PUNCTUATORS.indexOf(c) < 0) {
                    throw invalid("invalid escape '\\" + c + "' in \\q{}");
                }
                setPos(getPos() + 2);
                yield c;
            }
        };
    }
}
