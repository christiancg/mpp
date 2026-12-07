package org.ccg.mpp.simplejs.builtins.fs;

import java.util.List;
import java.util.function.Supplier;
import org.ccg.mpp.data.FileKind;
import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.builtins.buffer.BufferEncodings;
import org.ccg.mpp.simplejs.builtins.path.PosixPaths;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.FileAccess;
import org.ccg.mpp.simplejs.host.FileAccessException;
import org.ccg.mpp.simplejs.host.FileStat;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class FsSync {
    static final int F_OK = 0;
    static final int X_OK = 1;
    static final int W_OK = 2;
    static final int R_OK = 4;
    static final int COPYFILE_EXCL = 1;
    static final int COPYFILE_FICLONE = 2;
    static final int COPYFILE_FICLONE_FORCE = 4;
    private static final String PATH = "path";
    private static final FsOptions.Defaults READ_DEFAULTS = new FsOptions.Defaults(null, FsOptions.READ_FLAG);
    private static final FsOptions.Defaults WRITE_DEFAULTS = new FsOptions.Defaults(BufferEncodings.UTF8,
            FsOptions.WRITE_FLAG);
    private static final FsOptions.Defaults APPEND_DEFAULTS = new FsOptions.Defaults(BufferEncodings.UTF8,
            FsOptions.APPEND_FLAG);
    private static final FsOptions.Defaults LIST_DEFAULTS = new FsOptions.Defaults(BufferEncodings.UTF8, null);

    private final FileAccess files;
    private final InterpreterOps ops;
    private final Intrinsics intrinsics;
    private final FsStats stats;

    FsSync(FileAccess files, InterpreterOps ops, Intrinsics intrinsics, FsStats stats) {
        this.files = files;
        this.ops = ops;
        this.intrinsics = intrinsics;
        this.stats = stats;
    }

    private static JsValue arg(List<JsValue> args, int index) {
        return index < args.size() ? args.get(index) : JsUndefined.getInstance();
    }

    private String path(List<JsValue> args, int index, String argument) {
        final var value = arg(args, index);
        if (value instanceof JsString text && text.getValue().isEmpty()) {
            return "";
        }
        return FsPaths.of(value, argument, intrinsics);
    }

    private <T> T call(FsErrors.Site site, Supplier<T> action) {
        if (site.path().isEmpty() || "".equals(site.dest())) {
            throw FsErrors.of(FsErrors.ENOENT, site, intrinsics);
        }
        try {
            return action.get();
        } catch (FileAccessException failure) {
            throw FsErrors.of(failure, site, intrinsics);
        }
    }

    private void run(FsErrors.Site site, Runnable action) {
        call(site, () -> {
            action.run();
            return null;
        });
    }

    JsValue readFile(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), READ_DEFAULTS, ops, intrinsics);
        final var site = FsErrors.Site.of("open", path);
        if (!options.readsOnly()) {
            throw FsErrors.of(FsErrors.EINVAL, site, intrinsics);
        }
        final var read = call(site, () -> files.read(path, bytes -> InterpreterOps.charge(ops, bytes)));
        return content(read.bytes(), options.encoding());
    }

    private JsValue content(byte[] bytes, String encoding) {
        if (encoding == null) {
            return BufferBuiltins.adopt(bytes, ops, intrinsics);
        }
        final var text = FsEncodings.decode(bytes, encoding);
        InterpreterOps.chargeChars(ops, text.length());
        return new JsString(text);
    }

    JsValue writeFile(List<JsValue> args) {
        return write(args, WRITE_DEFAULTS);
    }

    JsValue appendFile(List<JsValue> args) {
        return write(args, APPEND_DEFAULTS);
    }

    private JsValue write(List<JsValue> args, FsOptions.Defaults defaults) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 2), defaults, ops, intrinsics);
        final var site = FsErrors.Site.of("open", path);
        final var mode = options.writeMode();
        if (mode == null) {
            throw FsErrors.of(FsErrors.EINVAL, site, intrinsics);
        }
        final var bytes = FsEncodings.dataBytes(arg(args, 1), options.encoding(), intrinsics);
        run(site, () -> files.write(path, bytes, mode));
        return JsUndefined.getInstance();
    }

    JsValue stat(List<JsValue> args) {
        return statAs(args, "stat");
    }

    JsValue lstat(List<JsValue> args) {
        return statAs(args, "lstat");
    }

    private JsValue statAs(List<JsValue> args, String syscall) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), READ_DEFAULTS, ops, intrinsics);
        final var site = FsErrors.Site.of(syscall, path);
        final var stat = statOf(path, site);
        if (stat == null) {
            if (!options.throwIfNoEntry()) {
                return JsUndefined.getInstance();
            }
            throw FsErrors.of(FsErrors.ENOENT, site, intrinsics);
        }
        return stats.stats(stat);
    }

    private FileStat statOf(String path, FsErrors.Site site) {
        final var stat = call(site, () -> files.stat(path));
        if (stat == null && PosixPaths.ROOT.equals(path)) {
            return new FileStat(PosixPaths.ROOT, FileKind.DIRECTORY, 0, 0);
        }
        return stat;
    }

    private FileStat existing(String path, FsErrors.Site site) {
        final var stat = statOf(path, site);
        if (stat == null) {
            throw FsErrors.of(FsErrors.ENOENT, site, intrinsics);
        }
        return stat;
    }

    JsValue readdir(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), LIST_DEFAULTS, ops, intrinsics);
        final var entries = call(FsErrors.Site.of("scandir", path), () -> files.list(path, options.recursive()));
        InterpreterOps.chargeElements(ops, entries.size());
        final var result = new JsArray();
        for (final var entry : entries) {
            if (options.withFileTypes()) {
                result.push(
                        stats.dirent(PosixPaths.basename(entry.path(), null), PosixPaths.dirname(entry.path()), entry));
            } else {
                result.push(new JsString(FsPaths.relativeTo(path, entry.path())));
            }
        }
        return result;
    }

    JsValue mkdir(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), LIST_DEFAULTS, ops, intrinsics);
        final var created = call(FsErrors.Site.of("mkdir", path), () -> files.makeDirectory(path, options.recursive()));
        if (!options.recursive() || created == 0) {
            return JsUndefined.getInstance();
        }
        return new JsString(FsPaths.ancestor(path, FsPaths.depth(path) - created + 1));
    }

    JsValue rm(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), LIST_DEFAULTS, ops, intrinsics);
        final var stat = statOf(path, FsErrors.Site.of("lstat", path));
        if (stat == null) {
            if (options.ignoreMissing()) {
                return JsUndefined.getInstance();
            }
            throw FsErrors.of(FsErrors.ENOENT, FsErrors.Site.of("lstat", path), intrinsics);
        }
        final var site = FsErrors.Site.of("rm", path);
        if (stat.isDirectory() && !options.recursive()) {
            throw FsErrors.of(FsErrors.EISDIR, site, intrinsics);
        }
        run(site, () -> files.delete(path, options.recursive()));
        return JsUndefined.getInstance();
    }

    JsValue rmdir(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var options = FsOptions.parse(arg(args, 1), LIST_DEFAULTS, ops, intrinsics);
        final var site = FsErrors.Site.of("rmdir", path);
        if (!existing(path, site).isDirectory()) {
            throw FsErrors.of(FsErrors.ENOTDIR, site, intrinsics);
        }
        run(site, () -> files.delete(path, options.recursive()));
        return JsUndefined.getInstance();
    }

    JsValue unlink(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var site = FsErrors.Site.of("unlink", path);
        if (existing(path, site).isDirectory()) {
            throw FsErrors.of(FsErrors.EISDIR, site, intrinsics);
        }
        run(site, () -> files.delete(path, false));
        return JsUndefined.getInstance();
    }

    JsValue rename(List<JsValue> args) {
        final var from = path(args, 0, "oldPath");
        final var to = path(args, 1, "newPath");
        run(new FsErrors.Site("rename", from, to), () -> files.move(from, to, true));
        return JsUndefined.getInstance();
    }

    JsValue copyFile(List<JsValue> args) {
        final var from = path(args, 0, "src");
        final var to = path(args, 1, "dest");
        final var modeArg = arg(args, 2);
        final var mode = modeArg instanceof JsUndefined ? 0 : (int) JsCoercion.toNumber(modeArg, ops);
        final var site = new FsErrors.Site("copyfile", from, to);
        final var read = call(site, () -> files.read(from, bytes -> InterpreterOps.charge(ops, bytes)));
        final var writeMode = (mode & COPYFILE_EXCL) != 0 ? FileWriteMode.CREATE : FileWriteMode.REPLACE;
        run(site, () -> files.write(to, read.bytes(), writeMode));
        return JsUndefined.getInstance();
    }

    JsValue access(List<JsValue> args) {
        final var path = path(args, 0, PATH);
        final var modeArg = arg(args, 1);
        final var mode = modeArg instanceof JsUndefined ? F_OK : (int) JsCoercion.toNumber(modeArg, ops);
        final var site = FsErrors.Site.of("access", path);
        final var stat = existing(path, site);
        final var denied = (mode & W_OK) != 0 && !call(site, () -> files.permits(path, true))
                || (mode & R_OK) != 0 && !call(site, () -> files.permits(path, false))
                || (mode & X_OK) != 0 && !stat.isDirectory();
        if (denied) {
            throw FsErrors.of(FsErrors.EACCES, site, intrinsics);
        }
        return JsUndefined.getInstance();
    }

    JsValue exists(List<JsValue> args) {
        try {
            final var path = path(args, 0, PATH);
            return JsBoolean.of(statOf(path, FsErrors.Site.of("access", path)) != null);
        } catch (JsThrowException | TypeErrorException | RangeErrorException failure) {
            return JsBoolean.FALSE;
        }
    }

    static JsObject constants() {
        final var constants = new JsObject();
        constants.set("F_OK", new JsNumber(F_OK));
        constants.set("R_OK", new JsNumber(R_OK));
        constants.set("W_OK", new JsNumber(W_OK));
        constants.set("X_OK", new JsNumber(X_OK));
        constants.set("COPYFILE_EXCL", new JsNumber(COPYFILE_EXCL));
        constants.set("COPYFILE_FICLONE", new JsNumber(COPYFILE_FICLONE));
        constants.set("COPYFILE_FICLONE_FORCE", new JsNumber(COPYFILE_FICLONE_FORCE));
        return constants;
    }
}
