package org.ccg.mpp.simplejs.builtins.path;

import java.util.ArrayDeque;
import java.util.List;

public final class PosixPaths {
    public static final String SEP = "/";
    public static final String ROOT = "/";
    public static final String DELIMITER = ":";
    private static final char SLASH = '/';
    private static final char DOT = '.';
    private static final String CURRENT = ".";
    private static final String PARENT = "..";
    private static final int PARENT_LENGTH = 2;

    private PosixPaths() {
    }

    public record Parsed(String root, String dir, String base, String ext, String name) {
    }

    private record Extension(int startPart, int startDot, int end, boolean hasExtension) {
    }

    public static String resolveFromRoot(String path) {
        return resolve(List.of(path));
    }

    public static boolean isAbsolute(String path) {
        return !path.isEmpty() && path.charAt(0) == SLASH;
    }

    public static String normalize(String path) {
        if (path.isEmpty()) {
            return CURRENT;
        }
        final var absolute = isAbsolute(path);
        final var trailingSeparator = path.charAt(path.length() - 1) == SLASH;
        var normalized = normalizeString(path, !absolute);
        if (normalized.isEmpty()) {
            if (absolute) {
                return ROOT;
            }
            return trailingSeparator ? "./" : CURRENT;
        }
        if (trailingSeparator) {
            normalized += SEP;
        }
        return absolute ? SEP + normalized : normalized;
    }

    public static String join(List<String> paths) {
        final var joined = new StringBuilder();
        for (final var path : paths) {
            if (!path.isEmpty()) {
                if (!joined.isEmpty()) {
                    joined.append(SLASH);
                }
                joined.append(path);
            }
        }
        return joined.isEmpty() ? CURRENT : normalize(joined.toString());
    }

    public static String resolve(List<String> paths) {
        final var parts = new ArrayDeque<String>();
        var resolvedAbsolute = false;
        for (var i = paths.size() - 1; i >= -1 && !resolvedAbsolute; i--) {
            final var path = i >= 0 ? paths.get(i) : ROOT;
            if (path.isEmpty()) {
                continue;
            }
            parts.addFirst(path);
            resolvedAbsolute = isAbsolute(path);
        }
        return SEP + normalizeString(String.join(SEP, parts), false);
    }

    public static String relative(String fromPath, String toPath) {
        if (fromPath.equals(toPath)) {
            return "";
        }
        final var from = resolveFromRoot(fromPath);
        final var to = resolveFromRoot(toPath);
        if (from.equals(to)) {
            return "";
        }
        final var fromLength = from.length() - 1;
        final var toLength = to.length() - 1;
        final var length = Math.min(fromLength, toLength);
        var lastCommonSep = -1;
        var i = 0;
        for (; i < length; i++) {
            final var fromCode = from.charAt(1 + i);
            if (fromCode != to.charAt(1 + i)) {
                break;
            }
            if (fromCode == SLASH) {
                lastCommonSep = i;
            }
        }
        if (i == length) {
            if (toLength > length) {
                if (to.charAt(1 + i) == SLASH) {
                    return to.substring(2 + i);
                }
                if (i == 0) {
                    return to.substring(1 + i);
                }
            } else if (fromLength > length) {
                if (from.charAt(1 + i) == SLASH) {
                    lastCommonSep = i;
                } else if (i == 0) {
                    lastCommonSep = 0;
                }
            }
        }
        final var out = new StringBuilder();
        for (i = 2 + lastCommonSep; i <= from.length(); i++) {
            if (i == from.length() || from.charAt(i) == SLASH) {
                out.append(out.isEmpty() ? PARENT : SEP + PARENT);
            }
        }
        return out + to.substring(1 + lastCommonSep);
    }

    public static String dirname(String path) {
        if (path.isEmpty()) {
            return CURRENT;
        }
        final var hasRoot = isAbsolute(path);
        var end = -1;
        var matchedSlash = true;
        for (var i = path.length() - 1; i >= 1; i--) {
            if (path.charAt(i) == SLASH) {
                if (!matchedSlash) {
                    end = i;
                    break;
                }
            } else {
                matchedSlash = false;
            }
        }
        if (end == -1) {
            return hasRoot ? ROOT : CURRENT;
        }
        if (hasRoot && end == 1) {
            return "//";
        }
        return path.substring(0, end);
    }

    public static String basename(String path, String suffix) {
        if (suffix != null && !suffix.isEmpty() && suffix.length() <= path.length()) {
            return basenameWithout(path, suffix);
        }
        var start = 0;
        var end = -1;
        var matchedSlash = true;
        for (var i = path.length() - 1; i >= 0; i--) {
            if (path.charAt(i) == SLASH) {
                if (!matchedSlash) {
                    start = i + 1;
                    break;
                }
            } else if (end == -1) {
                matchedSlash = false;
                end = i + 1;
            }
        }
        return end == -1 ? "" : path.substring(start, end);
    }

    private static String basenameWithout(String path, String suffix) {
        if (suffix.equals(path)) {
            return "";
        }
        var start = 0;
        var end = -1;
        var matchedSlash = true;
        var extIdx = suffix.length() - 1;
        var firstNonSlashEnd = -1;
        for (var i = path.length() - 1; i >= 0; i--) {
            final var code = path.charAt(i);
            if (code == SLASH) {
                if (!matchedSlash) {
                    start = i + 1;
                    break;
                }
                continue;
            }
            if (firstNonSlashEnd == -1) {
                matchedSlash = false;
                firstNonSlashEnd = i + 1;
            }
            if (extIdx >= 0) {
                if (code == suffix.charAt(extIdx)) {
                    extIdx--;
                    if (extIdx == -1) {
                        end = i;
                    }
                } else {
                    extIdx = -1;
                    end = firstNonSlashEnd;
                }
            }
        }
        if (start == end) {
            end = firstNonSlashEnd;
        } else if (end == -1) {
            end = path.length();
        }
        return path.substring(start, end);
    }

    public static String extname(String path) {
        final var extension = extensionOf(path, 0);
        return extension.hasExtension() ? path.substring(extension.startDot(), extension.end()) : "";
    }

    private static Extension extensionOf(String path, int start) {
        var startDot = -1;
        var startPart = 0;
        var end = -1;
        var matchedSlash = true;
        var preDotState = 0;
        for (var i = path.length() - 1; i >= start; i--) {
            final var code = path.charAt(i);
            if (code == SLASH) {
                if (!matchedSlash) {
                    startPart = i + 1;
                    break;
                }
                continue;
            }
            if (end == -1) {
                matchedSlash = false;
                end = i + 1;
            }
            if (code == DOT) {
                if (startDot == -1) {
                    startDot = i;
                } else if (preDotState != 1) {
                    preDotState = 1;
                }
            } else if (startDot != -1) {
                preDotState = -1;
            }
        }
        final var hasExtension = startDot != -1 && preDotState != 0
                && !(preDotState == 1 && startDot == end - 1 && startDot == startPart + 1);
        return new Extension(startPart, startDot, end, hasExtension);
    }

    public static Parsed parse(String path) {
        if (path.isEmpty()) {
            return new Parsed("", "", "", "", "");
        }
        final var absolute = isAbsolute(path);
        final var extension = extensionOf(path, absolute ? 1 : 0);
        final var startPart = extension.startPart();
        var base = "";
        var name = "";
        var ext = "";
        if (extension.end() != -1) {
            final var start = startPart == 0 && absolute ? 1 : startPart;
            base = path.substring(start, extension.end());
            if (extension.hasExtension()) {
                name = path.substring(start, extension.startDot());
                ext = path.substring(extension.startDot(), extension.end());
            } else {
                name = base;
            }
        }
        final String dir;
        if (startPart > 0) {
            dir = path.substring(0, startPart - 1);
        } else {
            dir = absolute ? ROOT : "";
        }
        return new Parsed(absolute ? ROOT : "", dir, base, ext, name);
    }

    public static String format(String root, String dir, String base, String name, String ext) {
        final var folder = dir.isEmpty() ? root : dir;
        final var file = base.isEmpty() ? name + formatExt(ext) : base;
        if (folder.isEmpty()) {
            return file;
        }
        return folder.equals(root) ? folder + file : folder + SEP + file;
    }

    private static String formatExt(String ext) {
        if (ext.isEmpty()) {
            return "";
        }
        return ext.charAt(0) == DOT ? ext : CURRENT + ext;
    }

    static String normalizeString(String path, boolean allowAboveRoot) {
        final var res = new StringBuilder();
        var lastSegmentLength = 0;
        var lastSlash = -1;
        var dots = 0;
        var code = '\0';
        for (var i = 0; i <= path.length(); i++) {
            if (i < path.length()) {
                code = path.charAt(i);
            } else if (code == SLASH) {
                break;
            } else {
                code = SLASH;
            }
            if (code == SLASH) {
                if (lastSlash != i - 1 && dots != 1) {
                    if (dots == PARENT_LENGTH) {
                        if (!endsWithParentSegment(res, lastSegmentLength)) {
                            if (!res.isEmpty()) {
                                final var cut = res.lastIndexOf(SEP);
                                res.setLength(Math.max(cut, 0));
                                lastSegmentLength = cut < 0 ? 0 : res.length() - 1 - res.lastIndexOf(SEP);
                                lastSlash = i;
                                dots = 0;
                                continue;
                            }
                        }
                        if (allowAboveRoot) {
                            res.append(res.isEmpty() ? PARENT : SEP + PARENT);
                            lastSegmentLength = PARENT_LENGTH;
                        }
                    } else {
                        if (!res.isEmpty()) {
                            res.append(SLASH);
                        }
                        res.append(path, lastSlash + 1, i);
                        lastSegmentLength = i - lastSlash - 1;
                    }
                }
                lastSlash = i;
                dots = 0;
            } else if (code == DOT && dots != -1) {
                dots++;
            } else {
                dots = -1;
            }
        }
        return res.toString();
    }

    private static boolean endsWithParentSegment(StringBuilder res, int lastSegmentLength) {
        return res.length() >= PARENT_LENGTH && lastSegmentLength == PARENT_LENGTH
                && res.charAt(res.length() - 1) == DOT && res.charAt(res.length() - PARENT_LENGTH) == DOT;
    }
}
