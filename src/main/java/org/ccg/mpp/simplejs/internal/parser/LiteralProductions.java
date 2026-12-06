package org.ccg.mpp.simplejs.internal.parser;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.elements.JsBaseElement;
import org.ccg.mpp.simplejs.elements.JsBaseElement.JsType;
import org.ccg.mpp.simplejs.elements.JsBigInt;
import org.ccg.mpp.simplejs.elements.JsIdentifier;
import org.ccg.mpp.simplejs.elements.JsNumber;
import org.ccg.mpp.simplejs.elements.JsOperator;
import org.ccg.mpp.simplejs.elements.JsSeparator;
import org.ccg.mpp.simplejs.elements.JsString;
import org.ccg.mpp.simplejs.elements.JsTemplateString;
import org.ccg.mpp.simplejs.elements.SourcePosition;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.nodes.ArrayExpression;
import org.ccg.mpp.simplejs.nodes.ArrowFunctionExpression;
import org.ccg.mpp.simplejs.nodes.AssignmentExpression;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.FunctionExpression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.JsNode;
import org.ccg.mpp.simplejs.nodes.NumberLiteral;
import org.ccg.mpp.simplejs.nodes.ObjectExpression;
import org.ccg.mpp.simplejs.nodes.Property;
import org.ccg.mpp.simplejs.nodes.SpreadElement;
import org.ccg.mpp.simplejs.nodes.StringLiteral;
import org.ccg.mpp.simplejs.nodes.TemplateLiteral;

abstract class LiteralProductions extends ClassProductions {
    protected LiteralProductions(String source, List<JsBaseElement> tokens, List<SourcePosition> positions,
            List<Boolean> newlineBefore, boolean strictScriptGoal) {
        super(source, tokens, positions, newlineBefore, strictScriptGoal);
    }

    protected Expression parseSeparatorPrimary() {
        final char c = ((JsSeparator) current()).getValue();
        return switch (c) {
            case '(' -> parseParenOrArrow();
            case '[' -> parseArray();
            case '{' -> parseObject();
            default -> throw error();
        };
    }

    protected Expression parseParenOrArrow() {
        if (matchingParenFollowedByArrow()) {
            final var start = spanStart();
            final var params = parseParams();
            if (newlineBeforeCurrent()) {
                throw error();
            }
            expectOperator("=>");
            return parseArrowBody(params, false, start);
        }
        expectSeparator('(');
        final var expr = withInAllowed(this::parseExpression);
        expectSeparator(')');
        getParenthesised().add(expr);
        if (isOperator("=") && (expr instanceof ObjectExpression || expr instanceof ArrayExpression)) {
            throw new SyntaxErrorException("Invalid destructuring assignment target");
        }
        return expr;
    }

    protected boolean matchingParenFollowedByArrow() {
        return matchingParenFollowedByArrowFrom(getPos());
    }

    protected boolean matchingParenFollowedByArrowFrom(int from) {
        var depth = 0;
        final var size = getTokens().size();
        for (var i = from; i < size; i++) {
            final var t = getTokens().get(i);
            if (t.getType() == JsType.SEPARATOR) {
                final char c = ((JsSeparator) t).getValue();
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        final var next = getTokens().get(Math.min(i + 1, size - 1));
                        return next.getType() == JsType.OPERATOR && "=>".equals(((JsOperator) next).getValue());
                    }
                }
            }
        }
        return false;
    }

    @Override
    protected ArrowFunctionExpression parseArrowBody(List<JsNode> params, boolean async, int start) {
        enterNesting();
        try {
            return parseArrowBodyLevel(params, async, start);
        } finally {
            leaveNesting();
        }
    }

    private ArrowFunctionExpression parseArrowBodyLevel(List<JsNode> params, boolean async, int start) {
        if (params.stream().anyMatch(GrammarPredicates::containsYieldOrAwait)) {
            throw new SyntaxErrorException("Arrow parameters may not contain 'yield' or 'await' expressions");
        }
        final var wasInFunctionBody = isInFunctionBody();
        final var wasAwaitReserved = isAwaitReserved();
        setInFunctionBody(true);
        setAwaitReserved(async);
        try {
            return inFunctionKind(async, () -> inBreakableBoundary(() -> {
                final ArrowFunctionExpression arrow;
                if (isSeparator('{')) {
                    final var body = inFunctionScope(params, this::parseBlockBody);
                    checkUseStrictWithSimpleParams(params, body);
                    arrow = new ArrowFunctionExpression(params, body, false, async);
                } else {
                    arrow = new ArrowFunctionExpression(params, parseAssignment(), true, async);
                }
                arrow.setSourceText(closureSource(start));
                return arrow;
            }));
        } finally {
            setInFunctionBody(wasInFunctionBody);
            setAwaitReserved(wasAwaitReserved);
        }
    }

    protected ArrayExpression parseArray() {
        expectSeparator('[');
        final var elements = new ArrayList<Expression>();
        var trailingComma = false;
        while (!isSeparator(']')) {
            if (matchSeparator(',')) {
                elements.add(null);
                trailingComma = false;
                continue;
            }
            elements.add(parseSpreadableExpression());
            trailingComma = false;
            if (!isSeparator(']')) {
                expectSeparator(',');
                trailingComma = true;
            }
        }
        expectSeparator(']');
        return new ArrayExpression(elements, trailingComma);
    }

    protected ObjectExpression parseObject() {
        expectSeparator('{');
        final var properties = new ArrayList<JsNode>();
        var trailingComma = false;
        if (!isSeparator('}')) {
            do {
                if (isSeparator('}')) {
                    break;
                }
                properties.add(parseObjectMember());
                trailingComma = matchSeparator(',');
            } while (trailingComma);
        }
        expectSeparator('}');
        final var object = new ObjectExpression(properties, trailingComma);
        if (hasDuplicateProto(properties)) {
            getDuplicateProto().add(object);
        }
        return object;
    }

    protected JsNode parseObjectMember() {
        if (matchOperator("...")) {
            return new SpreadElement(withInAllowed(this::parseAssignment));
        }
        return withInAllowed(this::parseProperty);
    }

    protected Property parseProperty() {
        final var start = spanStart();
        var async = false;
        if (isKeyword("async") && starOrKeyFollows() && !newlineBeforePeek()) {
            advance();
            async = true;
        }
        final var generator = matchOperator("*");
        var kind = "init";
        if (!async && !generator && (isIdentifier("get") || isIdentifier("set")) && beginsPropertyKey(peek())) {
            kind = ((JsIdentifier) current()).getValue();
            advance();
        }
        final var computed = isSeparator('[');
        final var identifierToken = current().getType() == JsType.IDENTIFIER;
        final var fromIdentifier = identifierToken || current().getType() == JsType.KEYWORD && keywordIsIdentifier();
        final var escapedReserved = identifierToken && ((JsIdentifier) current()).isEscaped()
                && isReservedWord(((JsIdentifier) current()).getValue());
        final var key = parsePropertyKey();
        if (isSeparator('(')) {
            final var parts = parseFunctionParts(generator, async, false, true);
            checkAccessorParams(kind, parts.params());
            final var value = new FunctionExpression(null, parts.params(), parts.body(), async, generator);
            value.setSourceText(closureSource(start));
            return new Property(key, value, computed, false, "init".equals(kind) ? "method" : kind);
        }
        if (async || generator || !"init".equals(kind)) {
            throw error();
        }
        if (matchOperator(":")) {
            return new Property(key, parseAssignment(), computed, false);
        }
        if (!computed && fromIdentifier) {
            if (escapedReserved) {
                throw new SyntaxErrorException(
                        "Keyword must not contain escaped characters: " + ((Identifier) key).getName());
            }
            if (matchOperator("=")) {
                return new Property(key, new AssignmentExpression("=", key, parseAssignment()), false, true);
            }
            return new Property(key, key, false, true);
        }
        throw error();
    }

    protected Expression parsePropertyKey() {
        if (isSeparator('[')) {
            advance();
            final var key = parseAssignment();
            expectSeparator(']');
            return key;
        }
        final var t = current();
        final Expression key = switch (t.getType()) {
            case STRING -> new StringLiteral(((JsString) t).getValue());
            case NUMBER -> new NumberLiteral(((JsNumber) t).getValue());
            case BIGINT -> new StringLiteral(((JsBigInt) t).getValue().toString());
            default -> literalPropertyKey(t);
        };
        advance();
        return key;
    }

    protected boolean beginsPropertyKey(JsBaseElement t) {
        return switch (t.getType()) {
            case IDENTIFIER, KEYWORD, STRING, NUMBER, BOOLEAN, NULL, UNDEFINED -> true;
            case SEPARATOR -> ((JsSeparator) t).getValue() == '[';
            default -> false;
        };
    }

    protected boolean starOrKeyFollows() {
        final var next = peek();
        return (next.getType() == JsType.OPERATOR && "*".equals(((JsOperator) next).getValue()))
                || beginsPropertyKey(next);
    }

    protected boolean isIdentifier(String name) {
        final var t = current();
        return t.getType() == JsType.IDENTIFIER && ((JsIdentifier) t).getValue().equals(name)
                && !((JsIdentifier) t).isEscaped();
    }

    @Override
    protected TemplateLiteral parseTemplate(JsTemplateString template, boolean tagged) {
        if (!tagged) {
            for (final var quasi : template.getQuasis()) {
                if (quasi == null) {
                    throw new SyntaxErrorException("Invalid escape sequence in template literal");
                }
            }
        }
        final var expressions = new ArrayList<Expression>();
        for (final var expressionTokens : template.getExpressions()) {
            final var nested = forTemplateExpression(expressionTokens);
            expressions.add(nested.parseTemplateExpression());
            setClosureNodes(getClosureNodes() + nested.getClosureNodes());
        }
        return new TemplateLiteral(template.getQuasis(), template.getRawQuasis(), expressions);
    }

    protected ParserProductions forTemplateExpression(List<JsBaseElement> tokens) {
        final var nested = new ParserProductions(null, tokens, null, null, isStrictScriptGoal());
        nested.setInGenerator(isInGenerator());
        nested.setInAsync(isInAsync());
        nested.setSuperCallAllowed(isSuperCallAllowed());
        nested.setInStaticBlock(isInStaticBlock());
        nested.setClassHasHeritage(isClassHasHeritage());
        nested.setPrivateScope(getPrivateScope());
        nested.setInFunctionBody(isInFunctionBody());
        nested.setInNonArrowFunction(isInNonArrowFunction());
        nested.setAwaitReserved(isAwaitReserved());
        return nested;
    }

    protected Expression parseTemplateExpression() {
        final var expr = parseExpression();
        if (!atEnd()) {
            throw error();
        }
        return expr;
    }
}
