package org.ccg.mpp.simplejs.internal.interpreter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.internal.Completion;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.nodes.ForInStatement;
import org.ccg.mpp.simplejs.values.JsArguments;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsCallableProperties;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsGlobalObject;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsValue;

final class ForInEnumeration {
    private final Interpreter interp;
    private final ProxyDispatch proxies;
    private final StatementEvaluator statementEvaluator;

    ForInEnumeration(Interpreter interp, ProxyDispatch proxies, StatementEvaluator statementEvaluator) {
        this.interp = interp;
        this.proxies = proxies;
        this.statementEvaluator = statementEvaluator;
    }

    Completion evalForIn(ForInStatement statement, Environment env, Set<String> labels) {
        final var target = statementEvaluator.getLoops().evalIterationSource(statement.getLeft(), statement.getRight(),
                env);
        final var targetOwnKeys = target instanceof JsObject object ? object.keys() : null;
        for (final var key : enumerateKeys(target)) {
            interp.tick();
            if (target instanceof JsObject object && targetOwnKeys.contains(key) && !object.has(key)
                    && !object.hasAccessor(key)) {
                continue;
            }
            final var iterationEnv = env.child();
            interp.getEvaluators().binding().bindForTarget(statement.getLeft(), new JsString(key), iterationEnv);
            final var completion = statementEvaluator.getLoops().evalIterationBody(statement.getBody(), iterationEnv);
            final var action = LoopAction.of(completion, labels);
            if (action == LoopAction.PROPAGATE) {
                return completion;
            }
            if (action == LoopAction.BREAK_LOOP) {
                break;
            }
        }
        return Completion.empty();
    }

    boolean isEnumerableProxyKey(JsProxy proxy, JsValue key) {
        final var descriptor = proxies.getOwnPropertyDescriptor(proxy, key);
        return descriptor instanceof JsObject desc && desc.has("enumerable")
                && JsCoercion.toBoolean(desc.get("enumerable"));
    }

    List<String> enumerateKeys(JsValue target) {
        final var result = new ArrayList<String>();
        final var seen = new HashSet<String>();
        var synthesised = false;
        for (var current = target; current != null;) {
            for (final var key : ownStringKeys(current)) {
                if (seen.add(key) && isEnumerableOwn(current, key)) {
                    result.add(key);
                }
            }
            if (current instanceof JsProxy || current instanceof JsGlobalObject) {
                break;
            }
            final var next = current.getProto();
            if (next == null && !synthesised && !(current instanceof JsObject)) {
                current = interp.getIntrinsics().protoFor(current);
                synthesised = true;
            } else {
                current = next;
            }
        }
        return result;
    }

    List<String> ownStringKeys(JsValue target) {
        if (target instanceof JsGlobalObject global) {
            return new ArrayList<>(global.getEnv().allGlobalNames());
        }
        if (target instanceof JsProxy proxy) {
            final var keys = new ArrayList<String>();
            for (final var key : proxies.ownKeys(proxy)) {
                if (key instanceof JsString string) {
                    keys.add(string.getValue());
                }
            }
            return keys;
        }
        if (target instanceof JsClass cls) {
            return new ArrayList<>(cls.getStaticOwner().keys());
        }
        if (target instanceof JsObject object) {
            return new ArrayList<>(object.keys());
        }
        if (target instanceof JsArray array) {
            final var keys = new ArrayList<String>();
            for (final var index : array.populatedIndices()) {
                InterpreterOps.pace(interp.getOps(), keys.size());
                keys.add(Integer.toString(index));
            }
            keys.addAll(array.namedPropertyKeys());
            return keys;
        }
        if (target instanceof JsString string) {
            final var keys = new ArrayList<String>();
            for (var i = 0; i < string.getValue().length(); i++) {
                keys.add(Integer.toString(i));
            }
            return keys;
        }
        if (target instanceof JsTypedArray typed) {
            final var keys = new ArrayList<String>();
            for (var i = 0; i < typed.length(); i++) {
                InterpreterOps.pace(interp.getOps(), i + 1L);
                keys.add(Integer.toString(i));
            }
            final var table = typed.ownProperties();
            if (table != null) {
                keys.addAll(table.keys());
            }
            return keys;
        }
        if (target instanceof JsArguments arguments) {
            return arguments.enumerablePropertyKeys();
        }
        if (target instanceof JsCallableProperties callable) {
            return callable.enumerablePropertyKeys();
        }
        final var keys = new ArrayList<String>();
        var visited = 0L;
        for (final var key : target.ownPropertyKeys()) {
            InterpreterOps.pace(interp.getOps(), ++visited);
            if (key instanceof JsString name) {
                keys.add(name.getValue());
            }
        }
        return keys;
    }

    boolean isEnumerableOwn(JsValue target, String key) {
        return switch (target) {
            case JsGlobalObject global -> global.getEnv().enumerableGlobalNames().contains(key);
            case JsProxy proxy -> isEnumerableProxyKey(proxy, new JsString(key));
            case JsClass cls -> cls.getStaticOwner().isEnumerable(key);
            case JsObject object -> object.isEnumerable(key);
            case JsArray array -> arrayKeyEnumerable(array, key);
            case JsTypedArray typed -> typedArrayKeyEnumerable(typed, key);
            case JsString _, JsArguments _, JsCallableProperties _ -> true;
            default -> {
                final var descriptor = target.getOwnProperty(new JsString(key));
                yield descriptor == null || !Boolean.FALSE.equals(descriptor.enumerable());
            }
        };
    }

    static boolean arrayKeyEnumerable(JsArray array, String key) {
        final var index = InterpreterUtils.arrayIndex(key);
        return index == null ? array.getPropFlags(key).enumerable() : array.getIndexFlags(index).enumerable();
    }

    static boolean typedArrayKeyEnumerable(JsTypedArray typed, String key) {
        final var index = InterpreterUtils.arrayIndex(key);
        if (index != null && index < typed.length()) {
            return true;
        }
        final var table = typed.ownProperties();
        return table != null && table.isEnumerable(key);
    }
}
