package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import java.util.concurrent.CompletionException;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.ServiceEndpoint;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsValue;

final class ResourceServiceStub {
    private ResourceServiceStub() {
    }

    static JsObject create(String name, ServiceEndpoint endpoint, ResourcesModule.Wiring wiring) {
        final var stub = new JsObject();
        for (final var function : endpoint.exports()) {
            stub.set(function, new JsNativeFunction(function, (_, args) -> NativeDepth.withHeadroom(wiring.ops(),
                    () -> call(name, function, endpoint, wiring, args))));
        }
        stub.freeze();
        return stub;
    }

    private static JsValue call(String name, String function, ServiceEndpoint endpoint, ResourcesModule.Wiring wiring,
            List<JsValue> args) {
        final var promise = new JsPromise(wiring.eventLoop());
        final var arguments = new JsonArray();
        try {
            for (final var argument : args) {
                arguments.add(EJsonInterop.toHostEjsonKeepingBytes(argument, wiring.ops()));
            }
        } catch (RuntimeException unconvertible) {
            promise.reject(wiring.intrinsics().makeError("TypeError",
                    "resources: the arguments of " + name + "." + function + " cannot be sent to the service"));
            return promise;
        }
        final var eventLoop = wiring.eventLoop();
        eventLoop.beginAsyncJob();
        try {
            endpoint.call(function, arguments, wiring.ops().deadlineNanos()).whenComplete(
                    (result, failure) -> eventLoop.completeAsyncJob(() -> settle(promise, result, failure, wiring)));
        } catch (RuntimeException refused) {
            eventLoop.completeAsyncJob(() -> settle(promise, null, refused, wiring));
        }
        return promise;
    }

    private static void settle(JsPromise promise, JsonBaseElement result, Throwable failure,
            ResourcesModule.Wiring wiring) {
        if (failure == null) {
            promise.resolve(EJsonInterop.fromEjson(result, wiring.intrinsics()));
            return;
        }
        final var cause = failure instanceof CompletionException wrapped && wrapped.getCause() != null
                ? wrapped.getCause()
                : failure;
        final var errorName = cause instanceof ScriptCallableException thrown ? thrown.getErrorName() : "Error";
        promise.reject(wiring.intrinsics().makeError(errorName, String.valueOf(cause.getMessage())));
    }
}
