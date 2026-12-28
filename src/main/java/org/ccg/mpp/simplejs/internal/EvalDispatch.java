package org.ccg.mpp.simplejs.internal;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.*;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.exceptions.UnsupportedNodeException;
import org.ccg.mpp.simplejs.internal.interpreter.HoistPlan;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.nodes.ArrayExpression;
import org.ccg.mpp.simplejs.nodes.ArrowFunctionExpression;
import org.ccg.mpp.simplejs.nodes.AssignmentExpression;
import org.ccg.mpp.simplejs.nodes.AwaitExpression;
import org.ccg.mpp.simplejs.nodes.BigIntLiteral;
import org.ccg.mpp.simplejs.nodes.BinaryExpression;
import org.ccg.mpp.simplejs.nodes.BlockStatement;
import org.ccg.mpp.simplejs.nodes.BooleanLiteral;
import org.ccg.mpp.simplejs.nodes.BreakStatement;
import org.ccg.mpp.simplejs.nodes.CallExpression;
import org.ccg.mpp.simplejs.nodes.ClassDeclaration;
import org.ccg.mpp.simplejs.nodes.ClassExpression;
import org.ccg.mpp.simplejs.nodes.ConditionalExpression;
import org.ccg.mpp.simplejs.nodes.ContinueStatement;
import org.ccg.mpp.simplejs.nodes.DoWhileStatement;
import org.ccg.mpp.simplejs.nodes.ExportDefaultDeclaration;
import org.ccg.mpp.simplejs.nodes.ExportNamedDeclaration;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.ExpressionStatement;
import org.ccg.mpp.simplejs.nodes.ForInStatement;
import org.ccg.mpp.simplejs.nodes.ForOfStatement;
import org.ccg.mpp.simplejs.nodes.ForStatement;
import org.ccg.mpp.simplejs.nodes.FunctionExpression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.IfStatement;
import org.ccg.mpp.simplejs.nodes.ImportDeclaration;
import org.ccg.mpp.simplejs.nodes.ImportExpression;
import org.ccg.mpp.simplejs.nodes.LabeledStatement;
import org.ccg.mpp.simplejs.nodes.LogicalExpression;
import org.ccg.mpp.simplejs.nodes.MemberExpression;
import org.ccg.mpp.simplejs.nodes.MetaProperty;
import org.ccg.mpp.simplejs.nodes.NewExpression;
import org.ccg.mpp.simplejs.nodes.NumberLiteral;
import org.ccg.mpp.simplejs.nodes.ObjectExpression;
import org.ccg.mpp.simplejs.nodes.RegexLiteral;
import org.ccg.mpp.simplejs.nodes.ReturnStatement;
import org.ccg.mpp.simplejs.nodes.SequenceExpression;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.nodes.StringLiteral;
import org.ccg.mpp.simplejs.nodes.SwitchStatement;
import org.ccg.mpp.simplejs.nodes.TaggedTemplateExpression;
import org.ccg.mpp.simplejs.nodes.TemplateLiteral;
import org.ccg.mpp.simplejs.nodes.ThrowStatement;
import org.ccg.mpp.simplejs.nodes.TryStatement;
import org.ccg.mpp.simplejs.nodes.UnaryExpression;
import org.ccg.mpp.simplejs.nodes.UpdateExpression;
import org.ccg.mpp.simplejs.nodes.VariableDeclaration;
import org.ccg.mpp.simplejs.nodes.WhileStatement;
import org.ccg.mpp.simplejs.nodes.YieldExpression;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class EvalDispatch {
    private final Interpreter interpreter;

    EvalDispatch(Interpreter interpreter) {
        this.interpreter = interpreter;
    }

    void hoist(List<Statement> body, Environment env) {
        applyPlan(HoistPlan.of(body, InterpreterUtils::collectBoundNames), env);
    }

    void hoistBlock(BlockStatement block, Environment env) {
        applyPlan(planFor(block), env);
    }

    HoistPlan planFor(BlockStatement block) {
        if (block.getHoistPlan() instanceof HoistPlan cached) {
            return cached;
        }
        final var plan = HoistPlan.of(block.getBody(), InterpreterUtils::collectBoundNames);
        block.setHoistPlan(plan);
        return plan;
    }

    private void applyPlan(HoistPlan plan, Environment env) {
        for (final var action : plan.actions()) {
            switch (action) {
                case HoistPlan.Action.DeclareLexical lexical -> env.declareLexical(lexical.name(), lexical.kind());
                case HoistPlan.Action.DeclareVar var -> env.declareVar(var.name());
                case HoistPlan.Action.DeclareFunction function -> {
                    final var declaration = function.declaration();
                    final var name = declaration.getName().getName();
                    env.declareFunction(name,
                            interpreter.getFunctionFactory().makeFunction(name, declaration.getParams(),
                                    declaration.getBody(), false, false, declaration.isAsync(),
                                    declaration.isGenerator(), env, declaration.getSourceText()));
                }
            }
        }
    }

    Completion evalStatement(Statement statement, Environment env) {
        interpreter.getCallStack().setPosition(statement.getPosition());
        final var stepper = interpreter.getStepper();
        if (stepper != null) {
            stepper.beforeStatement(statement, env);
        }
        try {
            return dispatchStatement(statement, env);
        } catch (SimpleJsRuntimeException error) {
            final var current = interpreter.getStepper();
            if (current != null) {
                current.onThrow(error);
            }
            throw interpreter.getCallStack().stamp(error);
        }
    }

    private Completion dispatchStatement(Statement statement, Environment env) {
        return switch (statement.getType()) {
            case BLOCK_STATEMENT -> interpreter.getEvaluators().statements().evalBlock((BlockStatement) statement, env);
            case EMPTY_STATEMENT, FUNCTION_DECLARATION, EXPORT_ALL_DECLARATION -> Completion.empty();
            case DEBUGGER_STATEMENT -> {
                final var stepper = interpreter.getStepper();
                if (stepper != null) {
                    stepper.debuggerStatement();
                }
                yield Completion.empty();
            }
            case EXPRESSION_STATEMENT ->
                Completion.normal(eval(((ExpressionStatement) statement).getExpression(), env));
            case VARIABLE_DECLARATION ->
                interpreter.getEvaluators().binding().evalVariableDeclaration((VariableDeclaration) statement, env);
            case IF_STATEMENT -> interpreter.getEvaluators().statements().evalIf((IfStatement) statement, env);
            case WHILE_STATEMENT ->
                interpreter.getEvaluators().statements().evalWhile((WhileStatement) statement, env, Set.of());
            case DO_WHILE_STATEMENT ->
                interpreter.getEvaluators().statements().evalDoWhile((DoWhileStatement) statement, env, Set.of());
            case FOR_STATEMENT ->
                interpreter.getEvaluators().statements().evalFor((ForStatement) statement, env, Set.of());
            case FOR_IN_STATEMENT ->
                interpreter.getEvaluators().statements().evalForIn((ForInStatement) statement, env, Set.of());
            case FOR_OF_STATEMENT ->
                interpreter.getEvaluators().statements().evalForOf((ForOfStatement) statement, env, Set.of());
            case LABELED_STATEMENT ->
                interpreter.getEvaluators().statements().evalLabeled((LabeledStatement) statement, env);
            case SWITCH_STATEMENT ->
                interpreter.getEvaluators().statements().evalSwitch((SwitchStatement) statement, env, Set.of());
            case BREAK_STATEMENT -> Completion.breakOut(labelName(((BreakStatement) statement).getLabel()));
            case CONTINUE_STATEMENT -> Completion.continueOut(labelName(((ContinueStatement) statement).getLabel()));
            case RETURN_STATEMENT ->
                interpreter.getEvaluators().statements().evalReturn((ReturnStatement) statement, env);
            case THROW_STATEMENT -> throw new JsThrowException(eval(((ThrowStatement) statement).getArgument(), env));
            case TRY_STATEMENT -> interpreter.getEvaluators().statements().evalTry((TryStatement) statement, env);
            case CLASS_DECLARATION ->
                interpreter.getEvaluators().classes().evalClassDeclaration((ClassDeclaration) statement, env);
            case IMPORT_DECLARATION -> {
                interpreter.getEvaluators().modules().bindImport((ImportDeclaration) statement, env);
                yield Completion.empty();
            }
            case EXPORT_NAMED_DECLARATION -> {
                final var declaration = ((ExportNamedDeclaration) statement).getDeclaration();
                yield declaration instanceof Statement inner ? evalStatement(inner, env) : Completion.empty();
            }
            case EXPORT_DEFAULT_DECLARATION -> {
                interpreter.getEvaluators().modules().evalExportDefault((ExportDefaultDeclaration) statement, env);
                yield Completion.empty();
            }
            default -> throw new UnsupportedNodeException(statement.getType().name());
        };
    }

    JsValue evalNamed(Expression expression, Environment env, String name) {
        if (name != null && expression instanceof ClassExpression classExpr && classExpr.getId() == null) {
            return interpreter.getEvaluators().classes().evalClassExpression(classExpr, env, name);
        }
        final var value = eval(expression, env);
        applyInferredName(expression, value, name);
        return value;
    }

    JsValue eval(Expression expression, Environment env) {
        return switch (expression.getType()) {
            case NUMBER_LITERAL -> ((NumberLiteral) expression).boxed();
            case BIGINT_LITERAL -> new JsBigInt(((BigIntLiteral) expression).getValue());
            case STRING_LITERAL -> ((StringLiteral) expression).boxed();
            case BOOLEAN_LITERAL -> JsBoolean.of(((BooleanLiteral) expression).getValue());
            case NULL_LITERAL -> JsNull.getInstance();
            case UNDEFINED_LITERAL -> JsUndefined.getInstance();
            case REGEX_LITERAL -> RegexTranslator.compile(((RegexLiteral) expression).getPattern(),
                    ((RegexLiteral) expression).getFlags());
            case TEMPLATE_LITERAL ->
                interpreter.getEvaluators().expressions().evalTemplate((TemplateLiteral) expression, env);
            case TAGGED_TEMPLATE_EXPRESSION -> interpreter.getEvaluators().expressions()
                    .evalTaggedTemplate((TaggedTemplateExpression) expression, env);
            case IDENTIFIER ->
                interpreter.getEvaluators().memberAccess().identifierValue(((Identifier) expression).getName(), env);
            case THIS_EXPRESSION -> env.resolveThis();
            case FUNCTION_EXPRESSION ->
                interpreter.getFunctionFactory().evalFunctionExpression((FunctionExpression) expression, env);
            case ARROW_FUNCTION_EXPRESSION ->
                interpreter.getFunctionFactory().evalArrowFunction((ArrowFunctionExpression) expression, env);
            case CALL_EXPRESSION -> interpreter.getEvaluators().memberAccess()
                    .unwrapShortCircuit(interpreter.getFunctionFactory().evalCall((CallExpression) expression, env));
            case NEW_EXPRESSION -> interpreter.getEvaluators().constructs().evalNew((NewExpression) expression, env);
            case ARRAY_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalArray((ArrayExpression) expression, env);
            case OBJECT_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalObject((ObjectExpression) expression, env);
            case UNARY_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalUnary((UnaryExpression) expression, env);
            case UPDATE_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalUpdate((UpdateExpression) expression, env);
            case BINARY_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalBinary((BinaryExpression) expression, env);
            case LOGICAL_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalLogical((LogicalExpression) expression, env);
            case ASSIGNMENT_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalAssignment((AssignmentExpression) expression, env);
            case CONDITIONAL_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalConditional((ConditionalExpression) expression, env);
            case SEQUENCE_EXPRESSION ->
                interpreter.getEvaluators().expressions().evalSequence((SequenceExpression) expression, env);
            case MEMBER_EXPRESSION -> interpreter.getEvaluators().memberAccess().unwrapShortCircuit(
                    interpreter.getEvaluators().memberAccess().evalMember((MemberExpression) expression, env));
            case CLASS_EXPRESSION ->
                interpreter.getEvaluators().classes().evalClassExpression((ClassExpression) expression, env);
            case YIELD_EXPRESSION ->
                interpreter.getEvaluators().functions().evalYield((YieldExpression) expression, env);
            case AWAIT_EXPRESSION ->
                interpreter.getEvaluators().functions().evalAwait((AwaitExpression) expression, env);
            case IMPORT_EXPRESSION ->
                interpreter.getEvaluators().modules().evalImportExpression((ImportExpression) expression, env);
            case META_PROPERTY -> evalMetaProperty((MetaProperty) expression, env);
            case SUPER_EXPRESSION -> throw new SyntaxErrorException("'super' keyword unexpected here");
            default -> throw new UnsupportedNodeException(expression.getType().name());
        };
    }

    JsValue evalMetaProperty(MetaProperty meta, Environment env) {
        return "new".equals(meta.getMeta())
                ? env.resolveNewTarget()
                : interpreter.getEvaluators().modules().evalMetaProperty();
    }
}
