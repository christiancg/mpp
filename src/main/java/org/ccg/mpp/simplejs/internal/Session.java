package org.ccg.mpp.simplejs.internal;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class Session implements AutoCloseable {
    private final Interpreter interpreter;
    private final ProgramOutcome outcome;
    private boolean closed;

    Session(Interpreter interpreter, ProgramOutcome outcome) {
        this.interpreter = interpreter;
        this.outcome = outcome;
    }

    public ProgramOutcome outcome() {
        return outcome;
    }

    public JsValue call(JsValue fn, List<JsValue> args) {
        if (closed) {
            throw new SimpleJsRuntimeException("Script session is closed");
        }
        try {
            final var value = interpreter.callValue(fn, JsUndefined.getInstance(), args);
            interpreter.getEventLoop().drainUntil(() -> JsPromise.isSettled(value));
            interpreter.getEventLoop().drain();
            return value;
        } catch (SimpleJsRuntimeException error) {
            throw interpreter.getCallStack().stamp(error);
        }
    }

    public JsonBaseElement toHostEjson(JsValue value) {
        if (closed) {
            throw new SimpleJsRuntimeException("Script session is closed");
        }
        try {
            return EJsonInterop.toHostEjson(value, interpreter.getOps());
        } catch (SimpleJsRuntimeException error) {
            throw interpreter.getCallStack().stamp(error);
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
            interpreter.getEventLoop().drain();
            interpreter.reportUnhandledRejections();
        } catch (RuntimeException | Error ignored) {
        } finally {
            interpreter.endRun();
        }
    }

    public Interpreter getInterpreter() {
        return interpreter;
    }
}
