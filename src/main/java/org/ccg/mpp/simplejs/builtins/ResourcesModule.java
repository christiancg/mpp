package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.ResourceAccess;
import org.ccg.mpp.simplejs.host.ResourceAccessException;
import org.ccg.mpp.simplejs.host.ResourceValue;
import org.ccg.mpp.simplejs.host.ScriptDoubles;
import org.ccg.mpp.simplejs.host.SecretRedaction;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ResourcesModule {
    public static final String SPECIFIER = "resources";
    public static final String NOT_AVAILABLE = "resources is not available here";

    private ResourcesModule() {
    }

    public record Wiring(ResourceAccess access, SecretRedaction redaction, InterpreterOps ops, Intrinsics intrinsics,
            EventLoop eventLoop, ScriptDoubles doubles, BiFunction<String, String, JsValue> instantiator) {
    }

    public static JsObject create(Wiring wiring) {
        final var module = new JsObject();
        module.set("get", hostCall("get", wiring, args -> get(wiring, nameOf(args, "get"))));
        module.set("has", hostCall("has", wiring, args -> has(wiring, nameOf(args, "has"))));
        module.set("names", hostCall("names", wiring, _ -> names(wiring)));
        module.set("instantiate",
                hostCall("instantiate", wiring, args -> instantiate(wiring, nameOf(args, "instantiate"))));
        return module;
    }

    private static JsValue has(Wiring wiring, String name) {
        return JsBoolean.of(doubled(wiring, name) || answer(wiring, () -> wiring.access().has(name)));
    }

    private static boolean doubled(Wiring wiring, String name) {
        return wiring.doubles() != null && wiring.doubles().hasResource(name);
    }

    private static JsValue instantiate(Wiring wiring, String name) {
        if (wiring.instantiator() == null) {
            throw new TypeErrorException("resources.instantiate is available only in tests");
        }
        final var source = answer(wiring, () -> wiring.access().serviceSource(name));
        if (source == null) {
            throw error(wiring, "resources: no service '" + name + "'");
        }
        return wiring.instantiator().apply(name, source);
    }

    private static JsNativeFunction hostCall(String name, Wiring wiring, Function<List<JsValue>, JsValue> body) {
        return new JsNativeFunction(name, (_, args) -> {
            if (wiring.access() == null) {
                throw error(wiring, NOT_AVAILABLE);
            }
            return NativeDepth.withHeadroom(wiring.ops(), () -> body.apply(args));
        });
    }

    private static String nameOf(List<JsValue> args, String function) {
        if (args.isEmpty() || !(args.getFirst() instanceof JsString name)) {
            throw new TypeErrorException("resources." + function + ": the name must be a string");
        }
        return name.getValue();
    }

    private static JsValue get(Wiring wiring, String name) {
        if (doubled(wiring, name)) {
            final var doubled = wiring.doubles().resource(name);
            return doubled == null ? JsUndefined.getInstance() : doubled;
        }
        final var value = answer(wiring, () -> wiring.access().get(name));
        return switch (value) {
            case null -> throw error(wiring, "resources: no resource '" + name + "'");
            case ResourceValue.Config config -> frozen(EJsonInterop.fromEjson(config.value(), wiring.intrinsics()));
            case ResourceValue.Secret secret -> {
                wiring.redaction().record(name, secret.value());
                final var text = textOf(secret.value());
                wiring.redaction().record(name, text);
                yield new JsString(text);
            }
            case ResourceValue.Service service -> {
                if (service.endpoint() == null) {
                    throw error(wiring, "resources: service '" + name + "' is not available");
                }
                yield ResourceServiceStub.create(name, service.endpoint(), wiring);
            }
        };
    }

    private static String textOf(JsonBaseElement secret) {
        return secret instanceof JsonString string ? string.getValue() : JsonBuiltins.EJSON.toJson(secret, null);
    }

    private static JsValue names(Wiring wiring) {
        final var names = new TreeSet<>(answer(wiring, () -> wiring.access().names()));
        if (wiring.doubles() != null) {
            names.addAll(wiring.doubles().resourceNames());
        }
        final var result = new JsArray();
        for (final var name : names) {
            result.push(new JsString(name));
        }
        return result;
    }

    private static <T> T answer(Wiring wiring, Supplier<T> question) {
        try {
            return question.get();
        } catch (ResourceAccessException failure) {
            throw error(wiring, failure.getMessage());
        }
    }

    static JsThrowException error(Wiring wiring, String message) {
        return new JsThrowException(wiring.intrinsics().makeError("Error", message));
    }

    private static JsValue frozen(JsValue value) {
        if (value instanceof JsObject object) {
            for (final var key : object.keys()) {
                frozen(object.get(key));
            }
            object.freeze();
        } else if (value instanceof JsArray array) {
            array.getElements().forEach(ResourcesModule::frozen);
            array.freeze();
        }
        return value;
    }
}
