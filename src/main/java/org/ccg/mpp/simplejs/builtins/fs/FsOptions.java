package org.ccg.mpp.simplejs.builtins.fs;

import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record FsOptions(String encoding, String flag, boolean recursive, boolean ignoreMissing, boolean withFileTypes,
        boolean throwIfNoEntry) {
    public static final String READ_FLAG = "r";
    public static final String WRITE_FLAG = "w";
    public static final String APPEND_FLAG = "a";

    public record Defaults(String encoding, String flag) {
    }

    public static FsOptions parse(JsValue options, Defaults defaults, InterpreterOps ops, Intrinsics intrinsics) {
        return switch (options) {
            case JsUndefined _, JsNull _, JsNumber _ ->
                new FsOptions(defaults.encoding(), defaults.flag(), false, false, false, true);
            case JsString name ->
                new FsOptions(FsEncodings.canonical(name, intrinsics), defaults.flag(), false, false, false, true);
            case JsObject object -> fromObject(object, defaults, ops, intrinsics);
            default -> throw NodeErrors.invalidArgType(intrinsics, "options",
                    "one of type string or an instance of Object", options);
        };
    }

    private static FsOptions fromObject(JsObject object, Defaults defaults, InterpreterOps ops, Intrinsics intrinsics) {
        final var encodingValue = member(object, "encoding", ops);
        final var encoding = encodingValue instanceof JsUndefined
                ? defaults.encoding()
                : FsEncodings.canonical(encodingValue, intrinsics);
        final var flagValue = member(object, "flag", ops);
        final var flag = flagValue instanceof JsUndefined ? defaults.flag() : JsCoercion.toStr(flagValue, ops);
        final var throwIfNoEntry = member(object, "throwIfNoEntry", ops);
        return new FsOptions(encoding, flag, truthy(object, "recursive", ops), truthy(object, "force", ops),
                truthy(object, "withFileTypes", ops),
                throwIfNoEntry instanceof JsUndefined || JsCoercion.toBoolean(throwIfNoEntry));
    }

    private static JsValue member(JsObject object, String name, InterpreterOps ops) {
        return ops.getMember(object, new JsString(name));
    }

    private static boolean truthy(JsObject object, String name, InterpreterOps ops) {
        return JsCoercion.toBoolean(member(object, name, ops));
    }

    public FileWriteMode writeMode() {
        return switch (flag) {
            case WRITE_FLAG -> FileWriteMode.REPLACE;
            case APPEND_FLAG -> FileWriteMode.APPEND;
            case "wx", "xw", "ax", "xa" -> FileWriteMode.CREATE;
            default -> null;
        };
    }

    public boolean readsOnly() {
        return READ_FLAG.equals(flag);
    }
}
