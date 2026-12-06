package org.ccg.mpp.simplejs.internal.parser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.elements.JsBaseElement;
import org.ccg.mpp.simplejs.elements.JsBaseElement.JsType;
import org.ccg.mpp.simplejs.elements.JsIdentifier;
import org.ccg.mpp.simplejs.elements.JsKeyword;
import org.ccg.mpp.simplejs.elements.JsTemplateString;
import org.ccg.mpp.simplejs.elements.SourcePosition;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.internal.lexer.LexerTables;
import org.ccg.mpp.simplejs.nodes.ArrowFunctionExpression;
import org.ccg.mpp.simplejs.nodes.BlockStatement;
import org.ccg.mpp.simplejs.nodes.ClassDeclaration;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.ImportDeclaration;
import org.ccg.mpp.simplejs.nodes.JsNode;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.nodes.TemplateLiteral;

abstract class ParserContext extends GrammarPredicates {
    protected static final Set<String> CONTEXTUAL_KEYWORDS = Set.of("of", "async");

    private final PatternConverter patterns = new PatternConverter(this);
    private final Set<Expression> parenthesised = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Expression> duplicateProto = Collections.newSetFromMap(new IdentityHashMap<>());
    private DeclarationScope scope = new DeclarationScope(null, true);
    private PrivateScope privateScope;
    private final Map<String, Boolean> labels = new HashMap<>();
    private final String source;
    private int iterationDepth;
    private int switchDepth;
    private boolean inStaticBlock;
    private boolean inGenerator;
    private boolean inAsync = true;
    private boolean awaitReserved;
    private boolean superCallAllowed;
    private boolean superPropertyAllowed;
    private boolean classHasHeritage;
    private final boolean strictScriptGoal;
    private boolean inFunctionBody;
    private boolean inNonArrowFunction;
    private int closureNodes;
    protected static final int MAX_NESTING = 200;
    private int nesting;

    protected final void enterNesting() {
        if (nesting >= MAX_NESTING) {
            throw new SyntaxErrorException("The script nests more than " + MAX_NESTING + " levels deep");
        }
        nesting++;
    }

    protected final void leaveNesting() {
        nesting--;
    }

    protected abstract Expression parsePrimary();

    protected abstract TemplateLiteral parseTemplate(JsTemplateString template, boolean tagged);

    protected abstract Identifier literalPropertyKey(JsBaseElement t);

    protected abstract void rejectCoverInitializedName(Expression expr);

    protected abstract boolean startsArrowFunction();

    protected abstract ArrowFunctionExpression parseArrowBody(List<JsNode> params, boolean async, int start);

    protected abstract FunctionParts parseFunctionParts(boolean generator, boolean async);

    protected abstract FunctionParts parseFunctionParts(boolean generator, boolean async, boolean superCall,
            boolean method);

    protected abstract Expression parseExpression();

    protected abstract Expression parseAssignment();

    protected abstract Statement parseStatement();

    protected abstract JsNode parseBindingTarget();

    protected abstract Identifier parseBindingIdentifier();

    protected abstract Identifier parseIdentifier();

    protected abstract Identifier consumeUndefinedAsIdentifier();

    protected abstract ClassDeclaration parseClassDeclaration();

    protected abstract ImportDeclaration parseImportDeclaration();

    protected abstract Statement parseExportDeclaration();

    protected abstract boolean isDynamicImportOrMeta();

    protected ParserContext(String source, List<JsBaseElement> tokens, List<SourcePosition> positions,
            List<Boolean> newlineBefore, boolean strictScriptGoal) {
        super(tokens, positions, newlineBefore);
        this.source = source;
        this.strictScriptGoal = strictScriptGoal;
    }

    protected int spanStart() {
        return source == null || getPositions() == null ? -1 : getPositions().get(getPos()).offset();
    }

    protected SourcePosition positionAt(int index) {
        return getPositions() == null ? null : getPositions().get(Math.min(index, getPositions().size() - 1));
    }

    protected final String closureSource(int start) {
        closureNodes++;
        return spanFrom(start);
    }

    protected String spanFrom(int start) {
        if (start < 0) {
            return null;
        }
        final var last = getPositions().get(Math.max(0, getPos() - 1));
        return source.substring(start, last.offset() + last.length());
    }

    protected <T> T inScope(Supplier<T> production) {
        scope = new DeclarationScope(scope, false);
        try {
            return production.get();
        } finally {
            scope = scope.getParent();
        }
    }

    protected <T> T inFunctionScope(List<JsNode> params, Supplier<T> production) {
        scope = new DeclarationScope(scope, true);
        try {
            for (final var param : params) {
                declareBoundNames(param, false);
            }
            return production.get();
        } finally {
            scope = scope.getParent();
        }
    }

    protected <T> T outsideGenerator(Supplier<T> production) {
        return inFunctionKind(false, production);
    }

    protected <T> T inFunctionKind(boolean async, Supplier<T> production) {
        final var wasInGenerator = inGenerator;
        final var wasInAsync = inAsync;
        setFunctionKind(false, async);
        try {
            return production.get();
        } finally {
            setFunctionKind(wasInGenerator, wasInAsync);
        }
    }

    protected void setFunctionKind(boolean generator, boolean async) {
        inGenerator = generator;
        inAsync = async;
    }

    protected void checkUseStrictWithSimpleParams(List<JsNode> params, BlockStatement body) {
        if (isSimpleParameterList(params) || !containsUseStrictDirective(body)) {
            return;
        }
        throw new SyntaxErrorException("Illegal 'use strict' directive in function with non-simple parameter list");
    }

    protected void declareBoundNames(JsNode target, boolean isLexical) {
        final var names = new ArrayList<String>();
        collectNames(target, names);
        for (final var name : names) {
            if (isLexical) {
                scope.declareLexical(name);
            } else {
                scope.declareVar(name);
            }
        }
    }

    protected void rejectTopLevelUsing(String kind) {
        if (strictScriptGoal && scope.getParent() == null) {
            throw new SyntaxErrorException("A " + kind + " declaration is not allowed at the top level of a script");
        }
    }

    protected void rejectOutsideFunctionCode(String construct) {
        if (strictScriptGoal && !inNonArrowFunction) {
            throw new SyntaxErrorException("'" + construct + "' is only allowed in function code");
        }
    }

    protected void rejectInScriptGoal(String construct) {
        if (strictScriptGoal) {
            throw new SyntaxErrorException(construct + " may only appear in a module");
        }
    }

    @SuppressWarnings("PMD.UnusedAssignment")
    protected <T> T inBreakableBoundary(Supplier<T> production) {
        final var enclosingLabels = new HashMap<>(labels);
        final var enclosingIterations = iterationDepth;
        final var enclosingSwitches = switchDepth;
        labels.clear();
        iterationDepth = 0;
        switchDepth = 0;
        try {
            return production.get();
        } finally {
            labels.clear();
            labels.putAll(enclosingLabels);
            iterationDepth = enclosingIterations;
            switchDepth = enclosingSwitches;
        }
    }

    protected boolean keywordIsIdentifier() {
        final var t = current();
        if (t.getType() != JsType.KEYWORD) {
            return false;
        }
        final var kw = ((JsKeyword) t).getValue();
        return CONTEXTUAL_KEYWORDS.contains(kw) || "await".equals(kw) && !awaitIsReserved();
    }

    protected boolean awaitIsReserved() {
        return awaitReserved;
    }

    protected boolean awaitIsIdentifierReference() {
        return !awaitIsReserved() && (!inAsync || !beginsExpression(peek()));
    }

    protected void rejectEscapedReserved() {
        if (current() instanceof JsIdentifier token && token.isEscaped() && isEscapeReserved(token.getValue())) {
            throw new SyntaxErrorException("Keyword must not contain escaped characters: " + token.getValue());
        }
    }

    protected boolean isEscapeReserved(String word) {
        if (CONTEXTUAL_KEYWORDS.contains(word)) {
            return false;
        }
        if ("await".equals(word)) {
            return awaitIsReserved();
        }
        return LexerTables.isReservedWord(word);
    }

    protected void validateBindingName(String name) {
        if ("await".equals(name)) {
            if (awaitIsReserved()) {
                throw new SyntaxErrorException("'await' cannot be used as a binding identifier in strict mode");
            }
            return;
        }
        if (ParserTables.STRICT_RESERVED.contains(name) || ParserTables.RESTRICTED_BINDINGS.contains(name)
                || isReservedWord(name)) {
            throw new SyntaxErrorException("'" + name + "' cannot be used as a binding identifier in strict mode");
        }
    }

    @SuppressWarnings("PMD.UnusedAssignment")
    protected <T> T withAwaitReserved(boolean reserved, Supplier<T> production) {
        final var wasAwaitReserved = awaitReserved;
        awaitReserved = reserved;
        try {
            return production.get();
        } finally {
            awaitReserved = wasAwaitReserved;
        }
    }

    boolean isAwaitReserved() {
        return awaitReserved;
    }

    void setAwaitReserved(boolean awaitReserved) {
        this.awaitReserved = awaitReserved;
    }

    boolean isClassHasHeritage() {
        return classHasHeritage;
    }

    void setClassHasHeritage(boolean classHasHeritage) {
        this.classHasHeritage = classHasHeritage;
    }

    int getClosureNodes() {
        return closureNodes;
    }

    void setClosureNodes(int closureNodes) {
        this.closureNodes = closureNodes;
    }

    Set<Expression> getDuplicateProto() {
        return duplicateProto;
    }

    boolean isInAsync() {
        return inAsync;
    }

    void setInAsync(boolean inAsync) {
        this.inAsync = inAsync;
    }

    boolean isInFunctionBody() {
        return inFunctionBody;
    }

    void setInFunctionBody(boolean inFunctionBody) {
        this.inFunctionBody = inFunctionBody;
    }

    boolean isInGenerator() {
        return inGenerator;
    }

    void setInGenerator(boolean inGenerator) {
        this.inGenerator = inGenerator;
    }

    boolean isInNonArrowFunction() {
        return inNonArrowFunction;
    }

    void setInNonArrowFunction(boolean inNonArrowFunction) {
        this.inNonArrowFunction = inNonArrowFunction;
    }

    boolean isInStaticBlock() {
        return inStaticBlock;
    }

    void setInStaticBlock(boolean inStaticBlock) {
        this.inStaticBlock = inStaticBlock;
    }

    int getIterationDepth() {
        return iterationDepth;
    }

    void setIterationDepth(int iterationDepth) {
        this.iterationDepth = iterationDepth;
    }

    Map<String, Boolean> getLabels() {
        return labels;
    }

    Set<Expression> getParenthesised() {
        return parenthesised;
    }

    PatternConverter getPatterns() {
        return patterns;
    }

    PrivateScope getPrivateScope() {
        return privateScope;
    }

    void setPrivateScope(PrivateScope privateScope) {
        this.privateScope = privateScope;
    }

    DeclarationScope getScope() {
        return scope;
    }

    boolean isStrictScriptGoal() {
        return strictScriptGoal;
    }

    boolean isSuperCallAllowed() {
        return superCallAllowed;
    }

    void setSuperCallAllowed(boolean superCallAllowed) {
        this.superCallAllowed = superCallAllowed;
    }

    boolean isSuperPropertyAllowed() {
        return superPropertyAllowed;
    }

    void setSuperPropertyAllowed(boolean superPropertyAllowed) {
        this.superPropertyAllowed = superPropertyAllowed;
    }

    int getSwitchDepth() {
        return switchDepth;
    }

    void setSwitchDepth(int switchDepth) {
        this.switchDepth = switchDepth;
    }
}
