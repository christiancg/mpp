package org.ccg.mpp.simplejs.builtins.fs;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NativeDepth;
import org.ccg.mpp.simplejs.host.FileAccess;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;

public final class FsModule {
    public static final String PROMISES = "promises";
    private static final String SYNC = "Sync";
    private static final List<String> UNSUPPORTED = List.of("open", "close", "read", "write", "fstat", "fsync",
            "ftruncate", "truncate", "readv", "writev", "opendir", "mkdtemp", "realpath", "cp", "statfs", "chmod",
            "lchmod", "fchmod", "chown", "lchown", "fchown", "utimes", "lutimes", "futimes", "symlink", "link",
            "readlink");
    private static final Set<String> CALLBACK_ONLY = Set.of("createReadStream", "createWriteStream", "watch",
            "watchFile", "unwatchFile");

    private FsModule() {
    }

    public static JsObject create(FileAccess files, InterpreterOps ops, Intrinsics intrinsics, EventLoop eventLoop) {
        final var sync = new FsSync(files, ops, intrinsics, new FsStats(ops, intrinsics));
        final var fs = new JsObject();
        final var promises = new JsObject();
        for (final var entry : operations(sync).entrySet()) {
            final var name = entry.getKey();
            final FsOperation operation = args -> NativeDepth.withHeadroom(ops, () -> entry.getValue().apply(args));
            fs.set(name + SYNC, new JsNativeFunction(name + SYNC, (_, args) -> operation.apply(args)));
            fs.set(name, FsCallbacks.wrap(name, operation, eventLoop, ops, intrinsics));
            promises.set(name, FsPromises.wrap(name, operation, eventLoop, intrinsics));
        }
        fs.set("existsSync", new JsNativeFunction("existsSync",
                (_, args) -> NativeDepth.withHeadroom(ops, () -> sync.exists(args))));
        for (final var name : UNSUPPORTED) {
            fs.set(name, unsupported(name, intrinsics));
            fs.set(name + SYNC, unsupported(name + SYNC, intrinsics));
            promises.set(name, FsPromises.wrap(name, _ -> {
                throw FsErrors.unsupported(name, intrinsics);
            }, eventLoop, intrinsics));
        }
        for (final var name : CALLBACK_ONLY) {
            fs.set(name, unsupported(name, intrinsics));
        }
        final var constants = FsSync.constants();
        fs.set("constants", constants);
        promises.set("constants", constants);
        fs.set(PROMISES, promises);
        return fs;
    }

    private static Map<String, FsOperation> operations(FsSync sync) {
        final var operations = new LinkedHashMap<String, FsOperation>();
        operations.put("readFile", sync::readFile);
        operations.put("writeFile", sync::writeFile);
        operations.put("appendFile", sync::appendFile);
        operations.put("stat", sync::stat);
        operations.put("lstat", sync::lstat);
        operations.put("readdir", sync::readdir);
        operations.put("mkdir", sync::mkdir);
        operations.put("rm", sync::rm);
        operations.put("rmdir", sync::rmdir);
        operations.put("unlink", sync::unlink);
        operations.put("rename", sync::rename);
        operations.put("copyFile", sync::copyFile);
        operations.put("access", sync::access);
        return operations;
    }

    private static JsNativeFunction unsupported(String name, Intrinsics intrinsics) {
        return new JsNativeFunction(name, (_, _) -> {
            throw FsErrors.unsupported(name, intrinsics);
        });
    }
}
