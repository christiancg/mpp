package org.ccg.mpp.simplejs.internal.interpreter;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.*;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.SymbolBuiltins;
import org.ccg.mpp.simplejs.exceptions.ReferenceErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.exceptions.UnsupportedNodeException;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.nodes.CallExpression;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.MemberExpression;
import org.ccg.mpp.simplejs.nodes.PrivateIdentifier;
import org.ccg.mpp.simplejs.nodes.SuperExpression;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;
import org.ccg.mpp.simplejs.values.PropertyDescriptor;

public record MemberAccessEvaluator(Interpreter interp) {
    public JsValue evalMember(MemberExpression member, Environment env) {
        if (member.getObject() instanceof SuperExpression) {
            return interp.getEvaluators().classes().evalSuperMemberRead(member, env);
        }
        final var target = evalChainObject(member.getObject(), env);
        if (target == Interpreter.SHORT_CIRCUIT) {
            return Interpreter.SHORT_CIRCUIT;
        }
        if (member.isOptional() && isNullish(target)) {
            return Interpreter.SHORT_CIRCUIT;
        }
        if (member.getProperty() instanceof PrivateIdentifier priv) {
            return interp.getEvaluators().privateMembers().getPrivateMember(target, priv.getName(), env);
        }
        return interp.getMemberByKey(target, memberKeyValue(member, env));
    }

    public JsValue evalChainObject(Expression expression, Environment env) {
        return switch (expression) {
            case MemberExpression member -> evalMember(member, env);
            case CallExpression call -> interp.evalCall(call, env);
            default -> interp.eval(expression, env);
        };
    }

    public JsValue unwrapShortCircuit(JsValue value) {
        return value == Interpreter.SHORT_CIRCUIT ? JsUndefined.getInstance() : value;
    }

    public String memberKey(MemberExpression member, Environment env) {
        if (member.isComputed()) {
            return JsCoercion.toStr(interp.eval(member.getProperty(), env), interp.getOps());
        }
        if (member.getProperty() instanceof Identifier id) {
            return id.getName();
        }
        throw new UnsupportedNodeException(member.getProperty().getType().name());
    }

    public JsValue memberKeyValue(MemberExpression member, Environment env) {
        if (member.isComputed()) {
            return interp.eval(member.getProperty(), env);
        }
        final var cached = member.staticKeyValue();
        if (cached != null) {
            return cached;
        }
        throw new UnsupportedNodeException(member.getProperty().getType().name());
    }

    public JsValue referenceKey(JsValue target, JsValue rawKey) {
        if (!(target instanceof JsProxy)) {
            requireReadable(target, rawKey);
        }
        return JsCoercion.toPropertyKey(rawKey, interp.getOps());
    }

    public void requireReadable(JsValue target, JsValue rawKey) {
        if (isNullish(target)) {
            throw new TypeErrorException(
                    "Cannot read properties of " + JsCoercion.describe(target) + keyDetail("reading", rawKey));
        }
    }

    public void requireWritable(JsValue target, JsValue rawKey) {
        if (isNullish(target)) {
            throw new TypeErrorException(
                    "Cannot set properties of " + JsCoercion.describe(target) + keyDetail("setting", rawKey));
        }
    }

    private static String keyDetail(String action, JsValue rawKey) {
        return switch (rawKey) {
            case JsSymbol symbol -> " (" + action + " '" + SymbolBuiltins.describe(symbol) + "')";
            case JsString _, JsNumber _, JsBoolean _, JsBigInt _, JsNull _, JsUndefined _ ->
                " (" + action + " '" + JsCoercion.describe(rawKey) + "')";
            default -> "";
        };
    }

    public boolean setPrimitiveMember(JsValue target, String key, JsValue value, JsValue receiver) {
        final var keyValue = new JsString(key);
        for (JsValue link = interp.getIntrinsics().protoFor(target); link != null;) {
            if (link instanceof JsProxy proxy) {
                return interp.getProxies().set(proxy, keyValue, value, receiver);
            }
            if (!(link instanceof JsObject object)) {
                return false;
            }
            if (object.hasAccessor(key)) {
                final var setter = object.getAccessorSetter(key);
                if (setter == null) {
                    return false;
                }
                interp.getEvaluators().functions().callValue(setter, receiver, List.of(value));
                return true;
            }
            link = object.getProto();
        }
        return false;
    }

    public JsValue getStaticMember(JsClass cls, String key) {
        if ("prototype".equals(key)) {
            return cls.getPrototype();
        }
        if ("name".equals(key) && !cls.hasStaticProp(key)) {
            return new JsString(cls.getName() == null ? "" : cls.getName());
        }
        final var getter = cls.findStaticGetter(key);
        if (getter != null) {
            return interp.getEvaluators().functions().callFunction(getter, cls, List.of());
        }
        final var method = cls.findStaticMethod(key);
        if (method != null) {
            return method;
        }
        for (var current = cls; current != null; current = current.getSuperClass()) {
            if (current.hasStaticProp(key)) {
                return current.getStaticProp(key);
            }
        }
        final var nativeSuper = cls.findNativeSuperClass();
        final JsValue target = nativeSuper != null ? nativeSuper : interp.getIntrinsics().proto(Proto.FUNCTION);
        return interp.getMember(target, key);
    }

    public JsValue identifierValue(String name, Environment env) {
        final var value = env.getOrNull(name);
        if (value != null) {
            return value;
        }
        final var inherited = interp.getGlobalObjectValue() == null ? null : inheritedGlobalValue(name);
        if (inherited == null) {
            throw new ReferenceErrorException(name + " is not defined");
        }
        return inherited;
    }

    public JsValue globalPropertyValue(String name) {
        final var global = interp.getGlobalObjectValue();
        if (global == null) {
            return null;
        }
        final var descriptor = global.getOwnProperty(new JsString(name));
        return descriptor == null ? inheritedGlobalValue(name) : descriptorValue(descriptor);
    }

    private JsValue inheritedGlobalValue(String name) {
        final var key = new JsString(name);
        for (JsValue proto = interp.getIntrinsics().proto(Proto.OBJECT); proto != null; proto = proto.getProto()) {
            final var descriptor = proto.getOwnProperty(key);
            if (descriptor != null) {
                return descriptorValue(descriptor);
            }
        }
        return null;
    }

    private JsValue descriptorValue(PropertyDescriptor descriptor) {
        if (descriptor.isAccessorDescriptor()) {
            final var getter = descriptor.getter();
            return getter == null || getter instanceof JsUndefined
                    ? JsUndefined.getInstance()
                    : interp.getEvaluators().functions().callValue(getter, interp.getGlobalObjectValue(), List.of());
        }
        return descriptor.value();
    }

    public List<JsValue> ownKeysOf(JsValue target) {
        return target instanceof JsProxy proxy
                ? interp.getProxies().ownKeys(proxy)
                : new ArrayList<>(target.ownPropertyKeys());
    }

    public boolean deleteMemberValue(JsValue target, JsValue rawKey) {
        final var keyValue = JsCoercion.toPropertyKey(rawKey, interp.getOps());
        if (target instanceof JsProxy proxy) {
            return interp.getProxies().delete(proxy, keyValue);
        }
        if (target instanceof JsArray array && !(keyValue instanceof JsSymbol)) {
            return deleteArrayElement(array, JsCoercion.toStr(keyValue, interp.getOps()));
        }
        return target.deleteOwnProperty(keyValue);
    }

}
