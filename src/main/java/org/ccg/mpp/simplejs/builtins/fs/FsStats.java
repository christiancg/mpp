package org.ccg.mpp.simplejs.builtins.fs;

import java.util.function.IntPredicate;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.host.FileStat;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDate;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

public final class FsStats {
    static final int FILE_MODE = 0x81A4;
    static final int DIRECTORY_MODE = 0x41ED;
    private static final int TYPE_MASK = 0xF000;
    private static final int FILE_TYPE = 0x8000;
    private static final int DIRECTORY_TYPE = 0x4000;
    private static final int BLOCK_SIZE = 4096;
    private static final int SECTOR_SIZE = 512;
    private static final String MODE = "mode";
    private static final String[] TIME_PREFIXES = {"atime", "mtime", "ctime", "birthtime"};
    private static final String[] ZERO_FIELDS = {"dev", "ino", "uid", "gid", "rdev"};
    private static final String[] ALWAYS_FALSE = {"isSymbolicLink", "isFIFO", "isSocket", "isBlockDevice",
            "isCharacterDevice"};

    private final JsObject statsProto = new JsObject();
    private final JsObject direntProto = new JsObject();
    private final InterpreterOps ops;

    FsStats(InterpreterOps ops, Intrinsics intrinsics) {
        this.ops = ops;
        statsProto.setProto(intrinsics.proto(Proto.OBJECT));
        direntProto.setProto(intrinsics.proto(Proto.OBJECT));
        install(statsProto, "isFile", mode -> (mode & TYPE_MASK) == FILE_TYPE);
        install(statsProto, "isDirectory", mode -> (mode & TYPE_MASK) == DIRECTORY_TYPE);
        install(direntProto, "isFile", mode -> (mode & TYPE_MASK) == FILE_TYPE);
        install(direntProto, "isDirectory", mode -> (mode & TYPE_MASK) == DIRECTORY_TYPE);
        for (final var name : ALWAYS_FALSE) {
            install(statsProto, name, _ -> false);
            install(direntProto, name, _ -> false);
        }
    }

    private void install(JsObject proto, String name, IntPredicate test) {
        final var function = new JsNativeFunction(name, (thisArg, _) -> JsBoolean.of(test.test(modeOf(thisArg))));
        proto.defineValue(name, function);
        proto.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }

    private int modeOf(JsValue receiver) {
        return (int) JsCoercion.toNumber(ops.getMember(receiver, new JsString(MODE)), ops);
    }

    static int modeOf(FileStat stat) {
        return stat.isDirectory() ? DIRECTORY_MODE : FILE_MODE;
    }

    JsObject stats(FileStat stat) {
        final var stats = new JsObject();
        stats.setProto(statsProto);
        for (final var field : ZERO_FIELDS) {
            stats.set(field, new JsNumber(0));
        }
        stats.set(MODE, new JsNumber(modeOf(stat)));
        stats.set("nlink", new JsNumber(1));
        stats.set("size", new JsNumber(stat.size()));
        stats.set("blksize", new JsNumber(BLOCK_SIZE));
        stats.set("blocks", new JsNumber(Math.ceilDiv(stat.size(), SECTOR_SIZE)));
        for (final var prefix : TIME_PREFIXES) {
            stats.set(prefix + "Ms", new JsNumber(stat.modifiedAt()));
        }
        for (final var prefix : TIME_PREFIXES) {
            stats.set(prefix, new JsDate(stat.modifiedAt()));
        }
        return stats;
    }

    JsObject dirent(String name, String parentPath, FileStat stat) {
        final var dirent = new JsObject();
        dirent.setProto(direntProto);
        dirent.set("name", new JsString(name));
        dirent.set("parentPath", new JsString(parentPath));
        dirent.set("path", new JsString(parentPath));
        dirent.defineValue(MODE, new JsNumber(modeOf(stat)));
        dirent.setFlags(MODE, JsObject.PropertyFlags.HIDDEN);
        return dirent;
    }
}
