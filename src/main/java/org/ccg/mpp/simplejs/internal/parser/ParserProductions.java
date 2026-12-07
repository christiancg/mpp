package org.ccg.mpp.simplejs.internal.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.ccg.mpp.simplejs.elements.JsBaseElement;
import org.ccg.mpp.simplejs.elements.JsBaseElement.JsType;
import org.ccg.mpp.simplejs.elements.JsBigInt;
import org.ccg.mpp.simplejs.elements.JsBoolean;
import org.ccg.mpp.simplejs.elements.JsIdentifier;
import org.ccg.mpp.simplejs.elements.JsKeyword;
import org.ccg.mpp.simplejs.elements.JsNumber;
import org.ccg.mpp.simplejs.elements.JsOperator;
import org.ccg.mpp.simplejs.elements.JsPrivateIdentifier;
import org.ccg.mpp.simplejs.elements.JsRegex;
import org.ccg.mpp.simplejs.elements.JsSeparator;
import org.ccg.mpp.simplejs.elements.JsString;
import org.ccg.mpp.simplejs.elements.JsTemplateString;
import org.ccg.mpp.simplejs.elements.SourcePosition;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.internal.RegexTranslator;
import org.ccg.mpp.simplejs.nodes.BigIntLiteral;
import org.ccg.mpp.simplejs.nodes.BooleanLiteral;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.FunctionExpression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.ImportExpression;
import org.ccg.mpp.simplejs.nodes.MetaProperty;
import org.ccg.mpp.simplejs.nodes.NullLiteral;
import org.ccg.mpp.simplejs.nodes.NumberLiteral;
import org.ccg.mpp.simplejs.nodes.Program;
import org.ccg.mpp.simplejs.nodes.RegexLiteral;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.nodes.StringLiteral;
import org.ccg.mpp.simplejs.nodes.SuperExpression;
import org.ccg.mpp.simplejs.nodes.ThisExpression;
import org.ccg.mpp.simplejs.nodes.UndefinedLiteral;

public final class ParserProductions extends LiteralProductions {
    public ParserProductions(String source, List<JsBaseElement> tokens, List<SourcePosition> positions,
            List<Boolean> newlineBefore, boolean strictScriptGoal) {
        super(source, tokens, positions, newlineBefore, strictScriptGoal);
    }

    @Override
    protected FunctionParts parseFunctionParts(boolean generator, boolean async) {
        return parseFunctionParts(generator, async, false, false);
    }

    @Override
    protected FunctionParts parseFunctionParts(boolean generator, boolean async, boolean superCall, boolean method) {
        final var wasSuperPropertyAllowed = isSuperPropertyAllowed();
        setSuperPropertyAllowed(method);
        try {
            return parseFunctionPartsInContext(generator, async, superCall);
        } finally {
            setSuperPropertyAllowed(wasSuperPropertyAllowed);
        }
    }

    private FunctionParts parseFunctionPartsInContext(boolean generator, boolean async, boolean superCall) {
        final var wasInStaticBlock = isInStaticBlock();
        final var wasInGenerator = isInGenerator();
        final var wasInAsync = isInAsync();
        final var wasSuperCallAllowed = isSuperCallAllowed();
        final var wasInFunctionBody = isInFunctionBody();
        final var wasInNonArrowFunction = isInNonArrowFunction();
        final var wasAwaitReserved = isAwaitReserved();
        setInStaticBlock(false);
        setSuperCallAllowed(superCall);
        setInFunctionBody(true);
        setInNonArrowFunction(true);
        setAwaitReserved(async);
        try {
            final var params = outsideGenerator(this::parseParams);
            setFunctionKind(generator, async);
            final var body = inBreakableBoundary(() -> inFunctionScope(params, this::parseBlockBody));
            checkUseStrictWithSimpleParams(params, body);
            return new FunctionParts(params, body);
        } finally {
            setInStaticBlock(wasInStaticBlock);
            setInGenerator(wasInGenerator);
            setInAsync(wasInAsync);
            setSuperCallAllowed(wasSuperCallAllowed);
            setInFunctionBody(wasInFunctionBody);
            setInNonArrowFunction(wasInNonArrowFunction);
            setAwaitReserved(wasAwaitReserved);
        }
    }

    public Program parseProgram() {
        final var body = new ArrayList<Statement>();
        while (!atEnd()) {
            body.add(parseStatement());
        }
        return new Program(body);
    }

    public int[] parseStatementLines() {
        final var lines = new TreeSet<Integer>();
        setStatementLineSink(lines::add);
        parseProgram();
        return lines.stream().mapToInt(Integer::intValue).toArray();
    }

    public Expression parseLoneExpression() {
        setInAsync(false);
        setInGenerator(false);
        setAwaitReserved(true);
        final var expression = parseExpression();
        if (!atEnd()) {
            throw new SyntaxErrorException("Unexpected token after the expression");
        }
        return expression;
    }

    @Override
    protected Expression parsePrimary() {
        final var t = current();
        switch (t.getType()) {
            case NUMBER -> {
                advance();
                return new NumberLiteral(((JsNumber) t).getValue());
            }
            case BIGINT -> {
                advance();
                return new BigIntLiteral(((JsBigInt) t).getValue());
            }
            case STRING -> {
                advance();
                return new StringLiteral(((JsString) t).getValue());
            }
            case BOOLEAN -> {
                advance();
                return new BooleanLiteral(((JsBoolean) t).getValue());
            }
            case NULL -> {
                advance();
                return new NullLiteral();
            }
            case UNDEFINED -> {
                advance();
                return new UndefinedLiteral();
            }
            case REGEX -> {
                advance();
                final var pattern = ((JsRegex) t).getPattern();
                final var flags = ((JsRegex) t).getFlags();
                RegexTranslator.compile(pattern, flags);
                return new RegexLiteral(pattern, flags);
            }
            case TEMPLATE_STRING -> {
                advance();
                return parseTemplate((JsTemplateString) t, false);
            }
            case IDENTIFIER -> {
                if (isInStaticBlock() && "arguments".equals(((JsIdentifier) t).getValue())) {
                    throw new SyntaxErrorException("'arguments' is not allowed in a class static block");
                }
                return parseIdentifierOrArrow();
            }
            case PRIVATE_IDENTIFIER -> {
                advance();
                if (!isKeyword("in")) {
                    throw error();
                }
                return referencePrivateName(((JsPrivateIdentifier) t).getValue());
            }
            case KEYWORD -> {
                return parseKeywordPrimary();
            }
            case SEPARATOR -> {
                return parseSeparatorPrimary();
            }
            default -> throw error();
        }
    }

    private Expression parseIdentifierOrArrow() {
        final var t = (JsIdentifier) current();
        if (t.isEscaped() && isEscapeReserved(t.getValue())) {
            throw new SyntaxErrorException("Keyword must not contain escaped characters: " + t.getValue());
        }
        if (isEscapeReserved(t.getValue()) || ParserTables.STRICT_RESERVED.contains(t.getValue())) {
            throw new SyntaxErrorException("'" + t.getValue() + "' cannot be used as an identifier in strict mode");
        }
        if (peek().getType() == JsType.OPERATOR && "=>".equals(((JsOperator) peek()).getValue())) {
            if (newlineBeforePeek()) {
                throw error();
            }
            final var start = spanStart();
            advance();
            advance();
            validateBindingName(t.getValue());
            return parseArrowBody(List.of(new Identifier(t.getValue())), false, start);
        }
        advance();
        return new Identifier(t.getValue());
    }

    private Expression parseKeywordPrimary() {
        final var kw = ((JsKeyword) current()).getValue();
        return switch (kw) {
            case "this" -> {
                advance();
                yield new ThisExpression();
            }
            case "function" -> parseFunctionExpression(false, spanStart());
            case "async" -> asyncStartsFunctionOrArrow() ? parseAsyncPrimary() : parseContextualIdentifier("async");
            case "of" -> parseContextualIdentifier("of");
            case "await" -> {
                if (awaitIsReserved()) {
                    throw error();
                }
                yield parseContextualIdentifier("await");
            }
            case "class" -> parseClassExpression();
            case "super" -> {
                rejectOutsideFunctionCode("super");
                advance();
                if (isSeparator('(')) {
                    if (!isSuperCallAllowed()) {
                        throw new SyntaxErrorException(
                                "'super' keyword unexpected here: a super call belongs to a derived constructor");
                    }
                } else if (!isSuperPropertyAllowed()) {
                    throw new SyntaxErrorException(
                            "'super' keyword unexpected here: a super property belongs to a method");
                }
                yield new SuperExpression();
            }
            case "import" -> parseImportExpressionOrMeta();
            default -> throw error();
        };
    }

    private Expression parseImportExpressionOrMeta() {
        expectKeyword("import");
        if (matchOperator(".")) {
            if (!isContextualKeyword("meta")) {
                throw error();
            }
            rejectInScriptGoal("import.meta");
            advance();
            return new MetaProperty("import", "meta");
        }
        expectSeparator('(');
        final var source = withInAllowed(this::parseAssignment);
        Expression options = null;
        if (matchSeparator(',') && !isSeparator(')')) {
            options = withInAllowed(this::parseAssignment);
            matchSeparator(',');
        }
        expectSeparator(')');
        return new ImportExpression(source, options);
    }

    @Override
    protected boolean isDynamicImportOrMeta() {
        final var next = peek();
        return (next.getType() == JsType.SEPARATOR && ((JsSeparator) next).getValue() == '(')
                || (next.getType() == JsType.OPERATOR && ".".equals(((JsOperator) next).getValue()));
    }

    private boolean asyncStartsFunctionOrArrow() {
        final var next = peek();
        if (next.getType() == JsType.KEYWORD && "function".equals(((JsKeyword) next).getValue())) {
            return !newlineBeforePeek();
        }
        if (newlineBeforePeek()) {
            return false;
        }
        if (next.getType() == JsType.SEPARATOR && ((JsSeparator) next).getValue() == '(') {
            return matchingParenFollowedByArrowFrom(getPos() + 1);
        }
        if (next.getType() != JsType.IDENTIFIER
                && !(next.getType() == JsType.KEYWORD && CONTEXTUAL_KEYWORDS.contains(((JsKeyword) next).getValue()))) {
            return false;
        }
        final var after = peekAt(2);
        return after.getType() == JsType.OPERATOR && "=>".equals(((JsOperator) after).getValue());
    }

    private Expression parseAsyncPrimary() {
        final var start = spanStart();
        expectKeyword("async");
        if (isKeyword("function")) {
            return parseFunctionExpression(true, start);
        }
        if (peek().getType() == JsType.OPERATOR && "=>".equals(((JsOperator) peek()).getValue())) {
            if (newlineBeforePeek()) {
                throw error();
            }
            final var param = withAwaitReserved(true, this::parseBindingIdentifier);
            expectOperator("=>");
            return parseArrowBody(List.of(param), true, start);
        }
        if (isSeparator('(') && matchingParenFollowedByArrow()) {
            final var params = withAwaitReserved(true, this::parseParams);
            if (newlineBeforeCurrent()) {
                throw error();
            }
            expectOperator("=>");
            return parseArrowBody(params, true, start);
        }
        throw error();
    }

    private FunctionExpression parseFunctionExpression(boolean async, int start) {
        expectKeyword("function");
        final var generator = matchOperator("*");
        final var name = withAwaitReserved(async, () -> identifierLikeAt(0) ? parseBindingIdentifier() : null);
        final var parts = parseFunctionParts(generator, async);
        final var expression = new FunctionExpression(name, parts.params(), parts.body(), async, generator);
        expression.setSourceText(closureSource(start));
        return expression;
    }

    @Override
    protected boolean startsArrowFunction() {
        if (isSeparator('(')) {
            return matchingParenFollowedByArrow();
        }
        final var asyncPrefix = isKeyword("async") && !newlineBeforePeek();
        final var start = asyncPrefix ? 1 : 0;
        final var head = peekAt(start);
        if (head.getType() == JsType.IDENTIFIER) {
            final var next = peekAt(start + 1);
            return next.getType() == JsType.OPERATOR && "=>".equals(((JsOperator) next).getValue());
        }
        return asyncPrefix && head.getType() == JsType.SEPARATOR && ((JsSeparator) head).getValue() == '('
                && matchingParenFollowedByArrowFrom(getPos() + 1);
    }
}
