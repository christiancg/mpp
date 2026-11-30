package org.ccg.mpp.simplejs.builtins.fs;

import java.util.Map;
import java.util.Set;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.host.FileAccessException;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;

public final class FsErrors {
    public static final String ENOENT = "ENOENT";
    public static final String EEXIST = "EEXIST";
    public static final String EISDIR = "EISDIR";
    public static final String ENOTDIR = "ENOTDIR";
    public static final String ENOTEMPTY = "ENOTEMPTY";
    public static final String EBUSY = "EBUSY";
    public static final String EFBIG = "EFBIG";
    public static final String ENOSPC = "ENOSPC";
    public static final String EINVAL = "EINVAL";
    public static final String EACCES = "EACCES";
    public static final String EPERM = "EPERM";
    public static final String EIO = "EIO";
    public static final String ENOSYS = "ENOSYS";
    private static final String KIND_MISMATCH = "409-21";
    private static final Set<String> FILE_SYSCALLS = Set.of("open", "unlink", "copyfile", "rm", "rename");
    private static final Map<String, SystemError> ERRORS = Map.ofEntries(
            Map.entry(ENOENT, new SystemError(-2, "no such file or directory")),
            Map.entry(EEXIST, new SystemError(-17, "file already exists")),
            Map.entry(EISDIR, new SystemError(-21, "illegal operation on a directory")),
            Map.entry(ENOTDIR, new SystemError(-20, "not a directory")),
            Map.entry(ENOTEMPTY, new SystemError(-39, "directory not empty")),
            Map.entry(EBUSY, new SystemError(-16, "resource busy or locked")),
            Map.entry(EFBIG, new SystemError(-27, "file too large")),
            Map.entry(ENOSPC, new SystemError(-28, "no space left on device")),
            Map.entry(EINVAL, new SystemError(-22, "invalid argument")),
            Map.entry(EACCES, new SystemError(-13, "permission denied")),
            Map.entry(EPERM, new SystemError(-1, "operation not permitted")),
            Map.entry(EIO, new SystemError(-5, "i/o error")),
            Map.entry(ENOSYS, new SystemError(-38, "function not implemented")));
    private static final Map<String, String> BY_ERROR_CODE = Map.ofEntries(Map.entry("404-14", ENOENT),
            Map.entry("409-20", EEXIST), Map.entry("409-11", EEXIST), Map.entry("409-22", ENOTEMPTY),
            Map.entry("409-23", EBUSY), Map.entry("413-2", EFBIG), Map.entry("413-3", ENOSPC),
            Map.entry("400-1", EINVAL), Map.entry("400-51", EINVAL), Map.entry("400-52", EINVAL),
            Map.entry("403-1", EACCES), Map.entry("409-6", EPERM));

    private FsErrors() {
    }

    private record SystemError(int errno, String description) {
    }

    public record Site(String syscall, String path, String dest) {
        public static Site of(String syscall, String path) {
            return new Site(syscall, path, null);
        }
    }

    public static String systemCodeOf(FileAccessException failure, String syscall) {
        if (failure.systemCode() != null) {
            return failure.systemCode();
        }
        final var errorCode = failure.errorCode();
        if (KIND_MISMATCH.equals(errorCode)) {
            return FILE_SYSCALLS.contains(syscall) ? EISDIR : ENOTDIR;
        }
        return errorCode == null ? EIO : BY_ERROR_CODE.getOrDefault(errorCode, EIO);
    }

    public static JsThrowException of(FileAccessException failure, Site site, Intrinsics intrinsics) {
        final var code = systemCodeOf(failure, site.syscall());
        final var error = error(code, site, intrinsics);
        if (EIO.equals(code) && failure.errorCode() != null) {
            final var cause = intrinsics.makeError("Error", failure.getMessage());
            cause.set("code", new JsString(failure.errorCode()));
            error.set("cause", cause);
        }
        return new JsThrowException(error);
    }

    public static JsThrowException of(String code, Site site, Intrinsics intrinsics) {
        return new JsThrowException(error(code, site, intrinsics));
    }

    public static JsThrowException unsupported(String name, Intrinsics intrinsics) {
        final var error = intrinsics.makeError("Error", "fs." + name + " is not supported");
        error.set("code", new JsString(ENOSYS));
        error.set("errno", new JsNumber(ERRORS.get(ENOSYS).errno()));
        return new JsThrowException(error);
    }

    private static JsObject error(String code, Site site, Intrinsics intrinsics) {
        final var system = ERRORS.get(code);
        final var message = new StringBuilder(code).append(": ").append(system.description()).append(", ")
                .append(site.syscall());
        if (site.path() != null) {
            message.append(" '").append(site.path()).append('\'');
        }
        if (site.dest() != null) {
            message.append(" -> '").append(site.dest()).append('\'');
        }
        final var error = intrinsics.makeError("Error", message.toString());
        error.set("errno", new JsNumber(system.errno()));
        error.set("code", new JsString(code));
        error.set("syscall", new JsString(site.syscall()));
        if (site.path() != null) {
            error.set("path", new JsString(site.path()));
        }
        if (site.dest() != null) {
            error.set("dest", new JsString(site.dest()));
        }
        return error;
    }
}
