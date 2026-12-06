package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.Map;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;

final class DomExceptionClass {
    private static final Map<String, Integer> LEGACY_CODES = Map.ofEntries(Map.entry("IndexSizeError", 1),
            Map.entry("HierarchyRequestError", 3), Map.entry("WrongDocumentError", 4),
            Map.entry("InvalidCharacterError", 5), Map.entry("NoModificationAllowedError", 7),
            Map.entry("NotFoundError", 8), Map.entry("NotSupportedError", 9), Map.entry("InvalidStateError", 11),
            Map.entry("SyntaxError", 12), Map.entry("InvalidModificationError", 13), Map.entry("NamespaceError", 14),
            Map.entry("InvalidAccessError", 15), Map.entry("TypeMismatchError", 17), Map.entry("SecurityError", 18),
            Map.entry("NetworkError", 19), Map.entry("AbortError", 20), Map.entry("URLMismatchError", 21),
            Map.entry("QuotaExceededError", 22), Map.entry("TimeoutError", 23), Map.entry("InvalidNodeTypeError", 24),
            Map.entry("DataCloneError", 25));

    record State(String message, String name) {
    }

    private DomExceptionClass() {
    }

    static NativeClass<State> create(WebApis web) {
        return new NativeClass<>("DOMException", 0, State.class, web.getIntrinsics().proto(Proto.ERROR), web.getOps(),
                args -> {
                    final var message = arg(args, 0) instanceof JsUndefined
                            ? ""
                            : JsCoercion.toStr(arg(args, 0), web.getOps());
                    final var name = arg(args, 1) instanceof JsUndefined
                            ? "Error"
                            : JsCoercion.toStr(arg(args, 1), web.getOps());
                    return new State(message, name);
                }).getter("name", state -> new JsString(state.name()))
                .getter("message", state -> new JsString(state.message()))
                .getter("code", state -> new JsNumber(LEGACY_CODES.getOrDefault(state.name(), 0)));
    }
}
