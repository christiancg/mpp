package org.ccg.mpp.simplejs.internal;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class Session implements AutoCloseable {
    public final Interpreter interpreter;
    public final Interpreter.ProgramOutcome outcome;
    public boolean closed;

    Session(Interpreter interpreter, Interpreter.ProgramOutcome outcome) {
        this.interpreter = interpreter;
        this.outcome = outcome;
    }

    public Interpreter.ProgramOutcome outcome() {
        return outcome;
    }

    public JsValue call(JsValue fn, List<JsValue> args) {
        if (closed) {
            throw new SimpleJsRuntimeException("Script session is closed");
        }
        try {
            final var value = interpreter.callValue(fn, JsUndefined.getInstance(), args);
            interpreter.eventLoop.drainUntil(() -> JsPromise.isSettled(value));
            interpreter.eventLoop.drain();
            return value;
        } catch (SimpleJsRuntimeException error) {
            throw interpreter.callStack.stamp(error);
        }
    }

    public JsonBaseElement toHostEjson(JsValue value) {
        if (closed) {
            throw new SimpleJsRuntimeException("Script session is closed");
        }
        try {
            return EJsonInterop.toHostEjson(value, interpreter.ops());
        } catch (SimpleJsRuntimeException error) {
            throw interpreter.callStack.stamp(error);
        }
    }

    public void charge(long bytes) {
        interpreter.charge(bytes);
    }

    public void release(long bytes) {
        interpreter.release(bytes);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            interpreter.eventLoop.drain();
            interpreter.reportUnhandledRejections();
        } catch (RuntimeException | Error ignored) {
        } finally {
            interpreter.endRun();
        }
    }
}
