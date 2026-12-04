package org.ccg.mpp.simplejs.internal.interpreter;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.*;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.ReferenceErrorException;
import org.ccg.mpp.simplejs.exceptions.ScriptLimitException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Completion;
import org.ccg.mpp.simplejs.internal.Coroutine;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.nodes.AwaitExpression;
import org.ccg.mpp.simplejs.nodes.BlockStatement;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.JsNode;
import org.ccg.mpp.simplejs.nodes.SpreadElement;
import org.ccg.mpp.simplejs.nodes.YieldExpression;
import org.ccg.mpp.simplejs.values.JsArguments;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsGenerator;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record FunctionInvoker(Interpreter interp) {
    public List<JsValue> evalArguments(List<Expression> arguments, Environment env) {
        final var values = new ArrayList<JsValue>();
        for (final var argument : arguments) {
            if (argument instanceof SpreadElement spread) {
                interp.expressions.spreadInto(values, interp.eval(spread.getArgument(), env));
            } else {
                values.add(interp.eval(argument, env));
            }
        }
        return values;
    }

    public JsValue callValue(JsValue callee, JsValue thisArg, List<JsValue> args) {
        interp.tick();
        return switch (callee) {
            case JsProxy proxy -> interp.proxies.apply(proxy, thisArg, args);
            case JsFunction function -> callFunction(function, thisArg, args);
            case JsNativeFunction nativeFunction -> invokeNative(nativeFunction, thisArg, args);
            case JsObject object when object == interp.intrinsics.functionProto -> JsUndefined.getInstance();
            default -> throw new TypeErrorException(JsCoercion.describe(callee) + " is not a function");
        };
    }

    public JsValue invokeNative(JsNativeFunction nativeFunction, JsValue thisArg, List<JsValue> args) {
        interp.ops.enterNested();
        interp.callStack.push(nativeFunction.getName(), CallStack.NATIVE_MODULE);
        try {
            return nativeFunction.invokeFromCaller(thisArg, args, interp.runningCoroutine());
        } catch (SimpleJsRuntimeException error) {
            throw interp.callStack.stamp(error);
        } finally {
            interp.callStack.pop();
            interp.ops.leaveNested();
        }
    }

    public JsValue callFunction(JsFunction function, JsValue thisArg, List<JsValue> args) {
        return callFunction(function, thisArg, args, JsUndefined.getInstance());
    }

    public JsValue callFunction(JsFunction function, JsValue thisArg, List<JsValue> args, JsValue newTarget) {
        interp.checkDeadline();
        if (interp.maxDepth >= 0 && interp.depth >= interp.maxDepth) {
            throw new ScriptLimitException("Script exceeded its maximum call depth");
        }
        interp.depth++;
        interp.callStack.push(function.getName(), function.getModuleName());
        try {
            final var activation = interp.activationFor(function);
            if (!function.isArrow()) {
                if (function.isDerivedConstructor()) {
                    activation.defineThisUninitialized(thisArg);
                } else {
                    activation.defineThis(thisArg);
                }
                activation.defineNewTarget(newTarget);
                if (function.usesArguments()) {
                    activation.declareFunction("arguments", makeArguments(args));
                }
            }
            if (function.isAsync() && !function.isGenerator()) {
                return runAsync(function, activation, args);
            }
            interp.binding.bindParams(function, args, activation);
            if (function.isAsync()) {
                return makeAsyncGenerator(function, activation);
            }
            if (function.isGenerator()) {
                return makeGenerator(function, activation);
            }
            final var result = runPlainFunction(function, activation);
            if (function.isDerivedConstructor()) {
                if (!isObjectLike(result) && !(result instanceof JsUndefined)) {
                    throw new TypeErrorException("Derived constructors may only return object or undefined");
                }
                if (!isObjectLike(result) && !activation.isThisInitialized()) {
                    throw new ReferenceErrorException(
                            "Must call super constructor before returning from a derived class constructor");
                }
                return isObjectLike(result) ? result : activation.resolveThis();
            }
            return result;
        } catch (SimpleJsRuntimeException error) {
            throw interp.callStack.stamp(error);
        } finally {
            interp.callStack.pop();
            interp.depth--;
        }
    }

    private JsValue runPlainFunction(JsFunction function, Environment activation) {
        final var outer = interp.swapRunningCoroutine(null);
        try {
            return runFunctionBody(function, activation);
        } finally {
            interp.swapRunningCoroutine(outer);
        }
    }

    public JsValue runFunctionBody(JsFunction function, Environment activation) {
        if (function.isExpressionBody()) {
            return interp.eval((Expression) function.getBody(), activation);
        }
        final var body = (BlockStatement) function.getBody();
        final var bodyEnv = bodyEnvironment(function, activation, body);
        interp.hoistBlock(body, bodyEnv);
        final var completion = interp.blockDeclaresUsing(body)
                ? interp.statements.runDisposing(bodyEnv,
                        () -> interp.statements.execStatements(body.getBody(), bodyEnv))
                : interp.statements.execStatements(body.getBody(), bodyEnv);
        return completion.kind() == Completion.Kind.RETURN ? completion.value() : JsUndefined.getInstance();
    }

    public Environment bodyEnvironment(JsFunction function, Environment activation, BlockStatement body) {
        if (!hasParameterExpressions(function.getParams())) {
            VarHoisting.hoistVars(body.getBody(), activation);
            return activation;
        }
        final var bodyEnv = activation.functionChild();
        bodyEnv.defineCoroutine(activation.resolveCoroutine());
        for (final var name : VarHoisting.varNames(body.getBody())) {
            if (bodyEnv.hasLocal(name)) {
                continue;
            }
            bodyEnv.declareVar(name);
            if (activation.hasLocal(name)) {
                bodyEnv.assign(name, activation.get(name));
            }
        }
        return bodyEnv;
    }

    public boolean hasParameterExpressions(List<JsNode> params) {
        for (final var param : params) {
            if (!(param instanceof Identifier)) {
                return true;
            }
        }
        return false;
    }

    public JsValue makeGenerator(JsFunction function, Environment activation) {
        final var coroutine = new Coroutine();
        interp.registerCoroutine(coroutine);
        coroutine.markGenerator();
        ownStackSegment(coroutine, function);
        activation.defineCoroutine(coroutine);
        coroutine.prime(() -> runFunctionBody(function, activation));
        final var generator = new JsGenerator(coroutine);
        final var proto = function.getPrototype();
        generator.setProto(proto instanceof JsObject object ? object : interp.intrinsics.iteratorProto);
        return generator;
    }

    public JsValue runAsync(JsFunction function, Environment activation, List<JsValue> args) {
        final var promise = new JsPromise(interp.eventLoop);
        final var coroutine = new Coroutine();
        interp.registerCoroutine(coroutine);
        coroutine.markAsync();
        ownStackSegment(coroutine, function);
        activation.defineCoroutine(coroutine);
        coroutine.startAsync(() -> {
            try {
                interp.binding.bindParams(function, args, activation);
                promise.resolve(runFunctionBody(function, activation));
            } catch (JsThrowException | TypeErrorException | ReferenceErrorException | RangeErrorException
                    | SyntaxErrorException error) {
                promise.reject(toErrorValue(error, interp.intrinsics));
            }
            return JsUndefined.getInstance();
        });
        return promise;
    }

    public JsValue makeAsyncGenerator(JsFunction function, Environment activation) {
        final var coroutine = new Coroutine();
        interp.registerCoroutine(coroutine);
        final var generator = new JsAsyncGenerator(coroutine);
        coroutine.markAsync();
        coroutine.markGenerator();
        ownStackSegment(coroutine, function);
        coroutine.setResumeObserver(escaped -> interp.members.observeAsyncGenerator(generator, escaped));
        activation.defineCoroutine(coroutine);
        coroutine.prime(() -> runFunctionBody(function, activation));
        final var proto = function.getPrototype();
        generator.setProto(proto instanceof JsObject object ? object : interp.intrinsics.asyncIteratorProto);
        return generator;
    }

    public void ownStackSegment(Coroutine coroutine, JsFunction function) {
        runsAs(coroutine, interp.callStack.segmentFor(function.getName(), function.getModuleName()));
    }

    public void runsAs(Coroutine coroutine, CallStack.Segment segment) {
        coroutine.setAroundResume(resume -> {
            final var saved = segment == null ? null : interp.callStack.swap(segment);
            final var resumer = interp.swapRunningCoroutine(coroutine);
            try {
                resume.run();
            } finally {
                interp.swapRunningCoroutine(resumer);
                if (segment != null) {
                    interp.callStack.leave(segment, saved, coroutine.isDone());
                }
            }
        });
    }

    public JsValue evalYield(YieldExpression yield, Environment env) {
        final var coroutine = env.resolveCoroutine();
        if (coroutine == null || !coroutine.isYieldAllowed()) {
            throw new SyntaxErrorException("yield is only valid inside a generator");
        }
        if (yield.isDelegate()) {
            return YieldDelegation.run(interp, coroutine, interp.eval(yield.getArgument(), env));
        }
        final var value = yield.getArgument() == null
                ? JsUndefined.getInstance()
                : interp.eval(yield.getArgument(), env);
        return coroutine.yieldOut(value);
    }

    public JsValue evalAwait(AwaitExpression await, Environment env) {
        final var coroutine = env.resolveCoroutine();
        if (coroutine == null || !coroutine.isAsync()) {
            throw new SyntaxErrorException("await is only valid inside an async function");
        }
        return coroutine.await(toPromise(interp.eval(await.getArgument(), env)));
    }

    public JsPromise toPromise(JsValue value) {
        if (value instanceof JsPromise promise) {
            interp.getMemberByKey(promise, new JsString("constructor"));
            return promise;
        }
        final var promise = new JsPromise(interp.eventLoop);
        promise.resolve(value);
        return promise;
    }

    public JsArguments makeArguments(List<JsValue> args) {
        return new ArgumentsObjects(interp).make(args);
    }

}
