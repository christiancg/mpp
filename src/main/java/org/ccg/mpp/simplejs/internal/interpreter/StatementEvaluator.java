package org.ccg.mpp.simplejs.internal.interpreter;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.matchesLabel;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.toErrorValue;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.ErrorBuiltins;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.ReferenceErrorException;
import org.ccg.mpp.simplejs.exceptions.ScriptAbortException;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Completion;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.JsOperators;
import org.ccg.mpp.simplejs.nodes.BlockStatement;
import org.ccg.mpp.simplejs.nodes.DoWhileStatement;
import org.ccg.mpp.simplejs.nodes.ForInStatement;
import org.ccg.mpp.simplejs.nodes.ForOfStatement;
import org.ccg.mpp.simplejs.nodes.ForStatement;
import org.ccg.mpp.simplejs.nodes.IfStatement;
import org.ccg.mpp.simplejs.nodes.LabeledStatement;
import org.ccg.mpp.simplejs.nodes.ReturnStatement;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.nodes.SwitchCase;
import org.ccg.mpp.simplejs.nodes.SwitchStatement;
import org.ccg.mpp.simplejs.nodes.TryStatement;
import org.ccg.mpp.simplejs.nodes.WhileStatement;
import org.ccg.mpp.simplejs.values.JsUndefined;

public final class StatementEvaluator {
    private final Interpreter interp;

    private final LoopEvaluator loops;

    private final ForInEnumeration forIn;

    public StatementEvaluator(Interpreter interp, MemberEvaluator members, ProxyDispatch proxies) {
        this.interp = interp;
        this.forIn = new ForInEnumeration(interp, proxies, this);
        this.loops = new LoopEvaluator(interp, members, this);
    }

    public Completion evalBlock(BlockStatement block, Environment env) {
        if (interp.blockIsScopeFree(block)) {
            interp.hoistBlock(block, env);
            return execStatements(block.getBody(), env);
        }
        final var blockEnv = env.child();
        interp.hoistBlock(block, blockEnv);
        if (!interp.blockDeclaresUsing(block)) {
            return execStatements(block.getBody(), blockEnv);
        }
        return runDisposing(blockEnv, () -> execStatements(block.getBody(), blockEnv));
    }

    public Completion execStatements(List<Statement> body, Environment env) {
        for (final var statement : body) {
            final var completion = interp.evalStatement(statement, env);
            if (!completion.isNormal()) {
                return completion;
            }
        }
        return Completion.empty();
    }

    public Completion runDisposing(Environment env, Supplier<Completion> body) {
        var result = Completion.empty();
        RuntimeException pending = null;
        try {
            result = body.get();
        } catch (ScriptAbortException abort) {
            throw abort;
        } catch (RuntimeException error) {
            pending = error;
        }
        return disposeScope(env, result, pending);
    }

    public Completion disposeScope(Environment env, Completion result, RuntimeException pending) {
        if (!env.hasDisposables()) {
            if (pending != null) {
                throw pending;
            }
            return result;
        }
        final var entries = env.disposables();
        var error = pending;
        for (var i = entries.size() - 1; i >= 0; i--) {
            final var entry = entries.get(i);
            try {
                final var outcome = isCallable(entry.method())
                        ? interp.callValue(entry.method(), entry.resource(), List.of())
                        : JsUndefined.getInstance();
                if (entry.async()) {
                    env.resolveCoroutine().await(interp.toPromise(outcome));
                }
            } catch (ScriptAbortException abort) {
                throw abort;
            } catch (RuntimeException disposeError) {
                error = error == null
                        ? disposeError
                        : new JsThrowException(ErrorBuiltins.makeSuppressedError(interp.getIntrinsics(),
                                toErrorValue(disposeError, interp.getIntrinsics()),
                                toErrorValue(error, interp.getIntrinsics()),
                                "An error was suppressed during disposal"));
            }
        }
        if (error != null) {
            throw error;
        }
        return result;
    }

    public Completion evalIf(IfStatement statement, Environment env) {
        if (JsCoercion.toBoolean(interp.eval(statement.getTest(), env))) {
            return interp.evalStatement(statement.getConsequent(), env);
        }
        if (statement.getAlternate() != null) {
            return interp.evalStatement(statement.getAlternate(), env);
        }
        return Completion.empty();
    }

    public Completion evalLabeled(LabeledStatement statement, Environment env) {
        final var labels = statement.getLabelSet();
        final var body = statement.getTarget();
        final var completion = switch (body.getType()) {
            case WHILE_STATEMENT -> loops.evalWhile((WhileStatement) body, env, labels);
            case DO_WHILE_STATEMENT -> loops.evalDoWhile((DoWhileStatement) body, env, labels);
            case FOR_STATEMENT -> loops.evalFor((ForStatement) body, env, labels);
            case FOR_IN_STATEMENT -> forIn.evalForIn((ForInStatement) body, env, labels);
            case FOR_OF_STATEMENT -> loops.evalForOf((ForOfStatement) body, env, labels);
            case SWITCH_STATEMENT -> evalSwitch((SwitchStatement) body, env, labels);
            default -> interp.evalStatement(body, env);
        };
        if (completion.kind() == Completion.Kind.BREAK && completion.label() != null
                && labels.contains(completion.label())) {
            return Completion.empty();
        }
        return completion;
    }

    public Completion evalReturn(ReturnStatement statement, Environment env) {
        final var argument = statement.getArgument();
        if (argument == null) {
            return Completion.returnValue(JsUndefined.getInstance());
        }
        final var value = interp.eval(argument, env);
        final var coroutine = env.resolveCoroutine();
        if (coroutine != null && coroutine.isAsync() && coroutine.isYieldAllowed()) {
            return Completion.returnValue(coroutine.await(interp.toPromise(value)));
        }
        return Completion.returnValue(value);
    }

    public Completion evalTry(TryStatement statement, Environment env) {
        var result = Completion.empty();
        RuntimeException pending = null;
        try {
            try {
                result = evalBlock(statement.getBlock(), env);
            } catch (JsThrowException | TypeErrorException | ReferenceErrorException | RangeErrorException
                    | SyntaxErrorException error) {
                if (statement.getHandler() == null) {
                    throw error;
                }
                result = interp.getEvaluators().binding().evalCatch(statement.getHandler(),
                        toErrorValue(error, interp.getIntrinsics()), env);
            }
        } catch (ScriptAbortException abort) {
            throw abort;
        } catch (RuntimeException error) {
            pending = error;
        }
        if (statement.getFinalizer() != null) {
            final var finalizer = evalBlock(statement.getFinalizer(), env);
            if (!finalizer.isNormal()) {
                return finalizer;
            }
        }
        if (pending != null) {
            throw pending;
        }
        return result;
    }

    public Completion evalSwitch(SwitchStatement statement, Environment env, Set<String> labels) {
        final var discriminant = interp.eval(statement.getDiscriminant(), env);
        final var switchEnv = env.child();
        for (final var switchCase : statement.getCases()) {
            interp.hoist(switchCase.getConsequent(), switchEnv);
        }
        final var cases = statement.getCases();
        var start = -1;
        var defaultIndex = -1;
        for (var i = 0; i < cases.size(); i++) {
            final var test = cases.get(i).getTest();
            if (test == null) {
                defaultIndex = i;
            } else if (JsOperators.strictEquals(discriminant, interp.eval(test, switchEnv))) {
                start = i;
                break;
            }
        }
        if (start == -1) {
            start = defaultIndex;
        }
        if (start == -1) {
            return Completion.empty();
        }
        final var begin = start;
        return runDisposing(switchEnv, () -> execSwitchCases(cases, begin, switchEnv, labels));
    }

    private Completion execSwitchCases(List<SwitchCase> cases, int start, Environment switchEnv, Set<String> labels) {
        for (var i = start; i < cases.size(); i++) {
            for (final var consequent : cases.get(i).getConsequent()) {
                final var completion = interp.evalStatement(consequent, switchEnv);
                if (completion.kind() == Completion.Kind.BREAK && matchesLabel(completion.label(), labels)) {
                    return Completion.empty();
                }
                if (!completion.isNormal()) {
                    return completion;
                }
            }
        }
        return Completion.empty();
    }
    public Completion evalWhile(WhileStatement statement, Environment env, Set<String> labels) {
        return loops.evalWhile(statement, env, labels);
    }

    public Completion evalDoWhile(DoWhileStatement statement, Environment env, Set<String> labels) {
        return loops.evalDoWhile(statement, env, labels);
    }

    public Completion evalFor(ForStatement statement, Environment env, Set<String> labels) {
        return loops.evalFor(statement, env, labels);
    }

    public Completion evalForOf(ForOfStatement statement, Environment env, Set<String> labels) {
        return loops.evalForOf(statement, env, labels);
    }

    public Completion evalForIn(ForInStatement statement, Environment env, Set<String> labels) {
        return forIn.evalForIn(statement, env, labels);
    }

    LoopEvaluator getLoops() {
        return loops;
    }
}
