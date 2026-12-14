package org.ccg.mpp.simplejs.internal.interpreter;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.*;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.object.ObjectDescriptors;
import org.ccg.mpp.simplejs.builtins.object.ObjectOwnKeys;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsGenerator;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsValue;

public final class InterpreterOpsBridge implements org.ccg.mpp.simplejs.builtins.InterpreterOps {
    private final Interpreter interp;

    public InterpreterOpsBridge(Interpreter interp) {
        this.interp = interp;
    }

    @Override
    public JsValue getMember(JsValue target, JsValue key) {
        return interp.getMemberByKey(target, key);
    }

    @Override
    public JsValue getMemberWithReceiver(JsValue target, JsValue key, JsValue receiver) {
        return interp.getMemberByKey(target, key, receiver);
    }

    @Override
    public boolean setMember(JsValue target, JsValue key, JsValue value) {
        return interp.setMemberByKey(target, key, value);
    }

    @Override
    public boolean setMemberWithReceiver(JsValue target, JsValue key, JsValue value, JsValue receiver) {
        return interp.setMemberByKey(target, key, value, receiver);
    }

    @Override
    public boolean has(JsValue target, JsValue key) {
        return interp.getEvaluators().hasMembers().hasMember(target, key);
    }

    @Override
    public boolean deleteMember(JsValue target, JsValue key) {
        return interp.getEvaluators().memberAccess().deleteMemberValue(target, key);
    }

    @Override
    public List<JsValue> ownKeys(JsValue target) {
        return interp.getEvaluators().memberAccess().ownKeysOf(target);
    }

    @Override
    public JsValue call(JsValue fn, JsValue thisArg, List<JsValue> args) {
        return interp.getEvaluators().functions().callValue(fn, thisArg, args);
    }

    @Override
    public JsValue construct(JsValue fn, List<JsValue> args, JsValue newTarget) {
        return interp.getEvaluators().constructs().constructValue(fn, args, newTarget);
    }

    @Override
    public JsValue getPrototypeOf(JsValue target) {
        if (target instanceof JsProxy proxy) {
            return interp.getProxies().getPrototypeOf(proxy);
        }
        if (target instanceof JsNativeFunction nativeFunction && nativeFunction.getOwnProto() != null) {
            return nativeFunction.getOwnProto();
        }
        if (target instanceof JsObject object) {
            return prototypeOfObject(object);
        }
        if (isNullish(target)) {
            return ObjectDescriptors.getPrototypeOf(List.of(target));
        }
        if ((target instanceof JsClass || target instanceof JsGenerator || target instanceof JsAsyncGenerator
                || target instanceof JsArray) && target.getProto() != null) {
            return target.getProto();
        }
        return interp.getIntrinsics().protoFor(target);
    }

    private JsValue prototypeOfObject(JsObject object) {
        final var proto = object.getProto();
        if (proto != null) {
            return proto;
        }
        final var intrinsics = interp.getIntrinsics();
        if (object.isProtoExplicitlyNull() || object == intrinsics.proto(Proto.OBJECT)) {
            return JsNull.getInstance();
        }
        return intrinsics.protoFor(object);
    }

    @Override
    public boolean setPrototypeOf(JsValue target, JsValue proto) {
        if (target instanceof JsProxy proxy) {
            return interp.getProxies().setPrototypeOf(proxy, proto);
        }
        return ObjectDescriptors.trySetPrototypeOf(target, proto, interp.getIntrinsics());
    }

    @Override
    public boolean isExtensible(JsValue target) {
        return target instanceof JsProxy proxy
                ? interp.getProxies().isExtensible(proxy)
                : JsCoercion.toBoolean(ObjectOwnKeys.isExtensible(List.of(target)));
    }

    @Override
    public boolean preventExtensions(JsValue target) {
        if (target instanceof JsProxy proxy) {
            return interp.getProxies().preventExtensions(proxy);
        }
        ObjectOwnKeys.preventExtensions(List.of(target));
        return true;
    }

    @Override
    public boolean defineProperty(JsValue target, JsValue key, JsValue descriptor) {
        final var propertyKey = JsCoercion.toPropertyKey(key, this);
        if (target instanceof JsProxy proxy) {
            return interp.getProxies().defineProperty(proxy, propertyKey, descriptor);
        }
        ObjectDescriptors.defineProperty(List.of(target, propertyKey, descriptor), this);
        return true;
    }

    @Override
    public JsValue getOwnPropertyDescriptor(JsValue target, JsValue key) {
        final var propertyKey = JsCoercion.toPropertyKey(key, this);
        return target instanceof JsProxy proxy
                ? interp.getProxies().getOwnPropertyDescriptor(proxy, propertyKey)
                : ObjectDescriptors.getOwnPropertyDescriptor(List.of(target, propertyKey));
    }

    @Override
    public java.time.ZoneId timeZone() {
        return interp.getHost().timeZone();
    }

    @Override
    public java.util.Locale locale() {
        return interp.getHost().locale();
    }

    @Override
    public void charge(long bytes) {
        interp.charge(bytes);
    }

    @Override
    public void release(long bytes) {
        interp.release(bytes);
    }

    @Override
    public void noteAllocation(long bytes) {
        interp.noteAllocation(bytes);
    }

    @Override
    public void tick() {
        interp.tick();
    }

    @Override
    public long deadlineNanos() {
        return interp.getDeadlineNanos();
    }

    @Override
    public int maxArrayLength() {
        return interp.getHost().limits().maxArrayLength();
    }

    @Override
    public void tick(long weight) {
        interp.tick(weight);
    }

    @Override
    public void enterNested() {
        interp.getCallDepth().enterNative();
    }

    @Override
    public void leaveNested() {
        interp.getCallDepth().exitNative();
    }
}
