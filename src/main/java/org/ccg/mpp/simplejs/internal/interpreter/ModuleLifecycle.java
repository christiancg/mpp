package org.ccg.mpp.simplejs.internal.interpreter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.GlobalScope;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.ScriptAbortException;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.internal.Completion;
import org.ccg.mpp.simplejs.internal.Coroutine;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.ModuleResult;
import org.ccg.mpp.simplejs.internal.ProgramOutcome;
import org.ccg.mpp.simplejs.nodes.ExportAllDeclaration;
import org.ccg.mpp.simplejs.nodes.ExportDefaultDeclaration;
import org.ccg.mpp.simplejs.nodes.ExportNamedDeclaration;
import org.ccg.mpp.simplejs.nodes.ImportDeclaration;
import org.ccg.mpp.simplejs.nodes.Program;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record ModuleLifecycle(Interpreter interp) {
    public ProgramOutcome evaluateTopLevelModule(Program program) {
        final var env = Environment.global();
        final var globalThis = GlobalScope.install(env, interp.getEventLoop(), interp::callValue, this::iterableToList,
                interp.getHost().console(), interp.getOps(), interp.getHost().network(), interp.getHost().limits(),
                interp.getIntrinsics(),
                () -> interp.getEvaluators().modules().bundledExports(ModuleEvaluator.streamsModule()),
                interp.getRunResources());
        env.defineThis(globalThis);
        interp.setGlobalObjectValue(globalThis);
        interp.setGlobalEnv(env);
        final var result = new ModuleResult();
        final var coroutine = new Coroutine();
        interp.getCoroutines().add(coroutine);
        coroutine.markAsync();
        env.defineCoroutine(coroutine);
        interp.getEvaluators().functions().runsAs(coroutine, null);
        final var scope = declaresModule(program) ? moduleScope(env, coroutine) : env;
        coroutine.startAsync(() -> {
            if (interp.getModuleBodyWrapper() == null) {
                evaluateModuleBody(program, scope, result);
            } else {
                interp.getModuleBodyWrapper().around(() -> evaluateModuleBody(program, scope, result));
            }
            return JsUndefined.getInstance();
        });
        markContractPromiseHandled(result);
        interp.getEventLoop().drainUntil(() -> coroutine.isDone() && JsPromise.isSettled(contract(result)));
        final var testReport = runRegisteredTests();
        if (!interp.getHost().serves()) {
            interp.getEventLoop().drain();
        }
        return new ProgramOutcome(result.getLast(), result.hasReturn(), result.getReturnValue(),
                result.getExportDefault(), result.getNamedExports(), testReport);
    }

    private JsPromise runRegisteredTests() {
        final var tests = interp.getRunResources().testRun();
        if (!tests.hasTests()) {
            return null;
        }
        final var report = tests.start(interp.getOps());
        interp.getEventLoop().drainUntil(() -> JsPromise.isSettled(report));
        interp.getRunResources().closePipes();
        return report;
    }

    private static boolean declaresModule(Program program) {
        for (final var statement : program.getBody()) {
            if (statement instanceof ImportDeclaration || statement instanceof ExportNamedDeclaration
                    || statement instanceof ExportDefaultDeclaration || statement instanceof ExportAllDeclaration) {
                return true;
            }
        }
        return false;
    }

    private static Environment moduleScope(Environment global, Coroutine coroutine) {
        final var scope = global.functionChild();
        scope.defineCoroutine(coroutine);
        scope.defineThis(JsUndefined.getInstance());
        return scope;
    }

    private static JsValue contract(ModuleResult result) {
        return result.hasReturn() ? result.getReturnValue() : result.getExportDefault();
    }

    public void markContractPromiseHandled(ModuleResult result) {
        if (contract(result) instanceof JsPromise promise) {
            promise.markHandled();
        }
    }

    public void reportUnhandledRejections() {
        if (!interp.getHost().limits().reportUnhandledRejections()) {
            return;
        }
        final var sink = interp.getHost().console();
        if (sink == null) {
            return;
        }
        for (final var promise : interp.getEventLoop().promises()) {
            if (promise.isUnhandledRejection()) {
                sink.accept("UnhandledPromiseRejection: " + JsCoercion.describe(promise.getResult()));
            }
        }
    }

    public void evaluateModuleBody(Program program, Environment env, ModuleResult result) {
        for (final var statement : program.getBody()) {
            if (statement instanceof ImportDeclaration importDeclaration) {
                interp.getEvaluators().modules().bindImport(importDeclaration, env);
            }
        }
        VarHoisting.hoistVars(program.getBody(), env);
        interp.hoist(program.getBody(), env);
        RuntimeException pending = null;
        try {
            runModuleStatements(program, env, result);
        } catch (ScriptAbortException abort) {
            throw abort;
        } catch (RuntimeException error) {
            pending = error;
        }
        interp.getEvaluators().statements().disposeScope(env, Completion.empty(), pending);
    }

    public JsValue importModule(String moduleId, String displayName, Supplier<Program> parser, Coroutine coroutine) {
        final var state = interp.getModuleRegistry().stateOf(moduleId);
        if (state == ModuleRegistry.State.EVALUATED) {
            return interp.getModuleRegistry().namespaceOf(moduleId);
        }
        if (state == ModuleRegistry.State.FAILED) {
            throw interp.getModuleRegistry().failureOf(moduleId);
        }
        if (state == ModuleRegistry.State.EVALUATING) {
            throw new JsThrowException(
                    interp.getIntrinsics().makeError("Error", "Circular import of module '" + moduleId + "'"));
        }
        interp.getCallDepth().enterModule();
        interp.getModuleRegistry().beginEvaluation(moduleId);
        final var previousModule = interp.getCallStack().enterModule(displayName);
        try {
            final var namespace = coroutine == null || !coroutine.isAsync()
                    ? evaluateDetached(parser.get(), displayName)
                    : evaluateModule(parser.get(), coroutine);
            interp.getModuleRegistry().complete(moduleId, namespace);
            return namespace;
        } catch (RuntimeException error) {
            interp.getModuleRegistry().fail(moduleId, error);
            throw error;
        } finally {
            interp.getCallStack().exitModule(previousModule);
            interp.getCallDepth().exitModule();
        }
    }

    public JsValue cacheBuiltinModule(String moduleId, Supplier<JsValue> factory) {
        final var state = interp.getModuleRegistry().stateOf(moduleId);
        if (state == ModuleRegistry.State.EVALUATED) {
            return interp.getModuleRegistry().namespaceOf(moduleId);
        }
        final var module = factory.get();
        interp.getModuleRegistry().complete(moduleId, module);
        return module;
    }

    private JsValue evaluateDetached(Program program, String displayName) {
        final var coroutine = new Coroutine();
        interp.registerCoroutine(coroutine);
        coroutine.markAsync();
        interp.getEvaluators().functions().runsAs(coroutine, interp.getCallStack().segmentFor(null, displayName));
        final var evaluation = new DetachedEvaluation();
        coroutine.startAsync(() -> {
            try {
                evaluation.namespace = evaluateModule(program, coroutine);
            } catch (RuntimeException failure) {
                evaluation.failure = failure;
            }
            return JsUndefined.getInstance();
        });
        interp.getEventLoop().drainUntil(coroutine::isDone);
        if (evaluation.failure != null) {
            throw evaluation.failure;
        }
        if (!coroutine.isDone()) {
            throw new JsThrowException(interp.getIntrinsics().makeError("Error",
                    "Module '" + displayName + "' awaited something that never settled"));
        }
        return evaluation.namespace;
    }

    private static final class DetachedEvaluation {
        private JsValue namespace;
        private RuntimeException failure;
    }

    public JsValue evaluateModule(Program program, Coroutine coroutine) {
        final var env = moduleScope(interp.getGlobalEnv(), coroutine);
        final var result = new ModuleResult();
        evaluateModuleBody(program, env, result);
        final var namespace = new JsObject();
        result.getNamedExports().forEach(namespace::set);
        namespace.set("default",
                result.getExportDefault() == null ? JsUndefined.getInstance() : result.getExportDefault());
        return namespace;
    }

    public void runModuleStatements(Program program, Environment env, ModuleResult result) {
        moduleLoop : for (final var statement : program.getBody()) {
            switch (statement) {
                case ImportDeclaration ignored -> {
                }
                case ExportDefaultDeclaration exportDefaultDeclaration -> result.setExportDefault(
                        interp.getEvaluators().modules().evalExportDefault(exportDefaultDeclaration, env));
                case ExportNamedDeclaration exportNamedDeclaration -> interp.getEvaluators().modules()
                        .evalExportNamed(exportNamedDeclaration, env, result.getNamedExports());
                case ExportAllDeclaration exportAllDeclaration ->
                    interp.getEvaluators().modules().evalExportAll(exportAllDeclaration, env, result.getNamedExports());
                default -> {
                    final var completion = interp.evalStatement(statement, env);
                    if (completion.kind() == Completion.Kind.RETURN) {
                        result.setHasReturn(true);
                        result.setReturnValue(completion.value());
                        break moduleLoop;
                    }
                    if (!completion.isNormal()) {
                        throw new SyntaxErrorException(
                                "Illegal " + completion.kind().name().toLowerCase(Locale.ROOT) + " statement");
                    }
                    result.setLast(completion.value());
                }
            }
        }
    }

    private List<JsValue> iterableToList(JsValue iterable) {
        final var result = new ArrayList<JsValue>();
        final var iteration = new Iteration(interp, iterable);
        var element = iteration.next();
        while (element != null) {
            result.add(element);
            element = iteration.next();
        }
        return result;
    }
}
