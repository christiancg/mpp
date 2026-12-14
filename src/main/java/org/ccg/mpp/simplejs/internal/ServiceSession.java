package org.ccg.mpp.simplejs.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.simplejs.ScriptService;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ServiceLimits;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.nodes.Program;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ServiceSession implements ScriptService {
    private final Interpreter interpreter;
    private final TurnBudget turns;
    private final Function<Throwable, ScriptCallableException> describer;
    private final Map<String, JsValue> functions;
    private final AtomicBoolean ending = new AtomicBoolean();
    private boolean stopped;

    private ServiceSession(Interpreter interpreter, TurnBudget turns,
            Function<Throwable, ScriptCallableException> describer, Map<String, JsValue> functions) {
        this.interpreter = interpreter;
        this.turns = turns;
        this.describer = describer;
        this.functions = functions;
    }

    public static ServiceSession open(Program program, HostBindings host, ServiceLimits limits,
            Function<Throwable, ScriptCallableException> describer) {
        final var interpreter = new Interpreter(host);
        final var turns = new TurnBudget(interpreter, limits);
        try {
            turns.begin();
            final var outcome = interpreter.evaluateTopLevelModule(program);
            return new ServiceSession(interpreter, turns, describer, functionsOf(outcome));
        } catch (SimpleJsRuntimeException error) {
            interpreter.endRun();
            throw interpreter.getCallStack().stamp(error);
        } catch (RuntimeException | Error failure) {
            interpreter.endRun();
            throw failure;
        }
    }

    private static Map<String, JsValue> functionsOf(ProgramOutcome outcome) {
        final var functions = new LinkedHashMap<String, JsValue>();
        outcome.namedExports().forEach((name, value) -> {
            if (InterpreterUtils.isCallable(value)) {
                functions.put(name, value);
            }
        });
        return functions;
    }

    @Override
    public List<String> exports() {
        return List.copyOf(functions.keySet());
    }

    @Override
    public CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments) {
        final var answer = new CompletableFuture<JsonBaseElement>();
        final var eventLoop = interpreter.getEventLoop();
        eventLoop.beginAsyncJob();
        eventLoop.completeAsyncJob(() -> invoke(function, arguments, answer));
        return answer;
    }

    @Override
    public void serve() {
        try {
            interpreter.getEventLoop().serve(() -> stopped, turns);
        } catch (SimpleJsRuntimeException error) {
            throw describer.apply(interpreter.getCallStack().stamp(error));
        } catch (RuntimeException | OutOfMemoryError | StackOverflowError failure) {
            throw describer.apply(failure);
        } finally {
            interpreter.endRun();
        }
    }

    @Override
    public void end() {
        if (ending.compareAndSet(false, true)) {
            interpreter.getEventLoop().completeAsyncJob(() -> stopped = true);
        }
    }

    private void invoke(String function, JsonArray arguments, CompletableFuture<JsonBaseElement> answer) {
        final var target = functions.get(function);
        if (target == null) {
            answer.completeExceptionally(
                    new ScriptCallableException("TypeError", "the service exports no function '" + function + "'"));
            return;
        }
        final var args = new ArrayList<JsValue>(arguments.size());
        for (final var argument : arguments) {
            args.add(EJsonInterop.fromEjson(argument, interpreter.getIntrinsics()));
        }
        final var settled = new JsPromise(interpreter.getEventLoop());
        try {
            settled.resolve(interpreter.callValue(target, JsUndefined.getInstance(), args));
        } catch (JsThrowException thrown) {
            settled.reject(thrown.getValue());
        } catch (SimpleJsRuntimeException error) {
            answer.completeExceptionally(failure(interpreter.getCallStack().stamp(error)));
            return;
        }
        settled.subscribe(value -> answer(answer, value),
                reason -> answer.completeExceptionally(failure(new JsThrowException(reason))));
    }

    private void answer(CompletableFuture<JsonBaseElement> answer, JsValue value) {
        final JsonBaseElement converted;
        try {
            converted = EJsonInterop.toHostEjsonKeepingBytes(value, interpreter.getOps());
        } catch (SimpleJsRuntimeException unconvertible) {
            answer.completeExceptionally(new ScriptCallableException("TypeError",
                    "the result cannot be sent back: " + unconvertible.getMessage()));
            return;
        }
        answer.complete(converted == null ? JsonNull.INSTANCE : converted);
    }

    private ScriptCallableException failure(Throwable cause) {
        final var described = describer.apply(cause);
        return new ScriptCallableException(described.getErrorName(), described.getMessage());
    }
}
