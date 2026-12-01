package org.ccg.mpp.simplejs.builtins.fs;

import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.path.PosixPaths;
import org.ccg.mpp.simplejs.values.JsValue;

public final class FsPaths {
    private FsPaths() {
    }

    public static String of(JsValue value, String argument, Intrinsics intrinsics) {
        return PosixPaths.resolveFromRoot(NodeErrors.requireString(intrinsics, value, argument));
    }

    static String relativeTo(String folder, String path) {
        return path.substring(folder.equals(PosixPaths.ROOT) ? 1 : folder.length() + 1);
    }

    static int depth(String path) {
        return path.equals(PosixPaths.ROOT) ? 0 : path.split(PosixPaths.SEP, -1).length - 1;
    }

    static String ancestor(String path, int depth) {
        var end = 0;
        for (var i = 0; i < depth; i++) {
            end = path.indexOf(PosixPaths.SEP, end + 1);
            if (end < 0) {
                return path;
            }
        }
        return path.substring(0, end);
    }
}
