package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.web.UrlParser.EOF;
import static org.ccg.mpp.simplejs.builtins.web.UrlParser.isAlpha;

import java.util.ArrayList;
import java.util.Locale;
import org.ccg.mpp.simplejs.builtins.web.UrlParser.State;
import org.ccg.mpp.simplejs.builtins.web.UrlParser.Step;

final class UrlPaths {
    private UrlPaths() {
    }

    static Step file(UrlParser p, int c) {
        p.url.scheme = "file";
        p.url.host = "";
        if (c == '/' || c == '\\') {
            p.state = State.FILE_SLASH;
        } else if (p.base != null && "file".equals(p.base.scheme)) {
            p.url.host = p.base.host;
            p.url.path = new ArrayList<>(p.base.path);
            p.url.query = p.base.query;
            if (c == '?') {
                p.url.query = "";
                p.state = State.QUERY;
            } else if (c == '#') {
                p.url.fragment = "";
                p.state = State.FRAGMENT;
            } else if (c != EOF) {
                p.url.query = null;
                if (startsWithDriveLetter(p, p.pointer)) {
                    p.url.path = new ArrayList<>();
                } else {
                    p.url.shortenPath();
                }
                p.state = State.PATH;
                p.pointer--;
            }
        } else {
            p.state = State.PATH;
            p.pointer--;
        }
        return Step.CONTINUE;
    }

    static void fileSlash(UrlParser p, int c) {
        if (c == '/' || c == '\\') {
            p.state = State.FILE_HOST;
            return;
        }
        if (p.base != null && "file".equals(p.base.scheme)) {
            p.url.host = p.base.host;
            if (!startsWithDriveLetter(p, p.pointer) && !p.base.path.isEmpty()
                    && isNormalizedDriveLetter(p.base.path.getFirst())) {
                p.url.path.add(p.base.path.getFirst());
            }
        }
        p.state = State.PATH;
        p.pointer--;
    }

    static Step fileHost(UrlParser p, int c) {
        if (c != EOF && c != '/' && c != '\\' && c != '?' && c != '#') {
            p.buffer.appendCodePoint(c);
            return Step.CONTINUE;
        }
        p.pointer--;
        if (p.override == null && isDriveLetter(p.buffer.toString())) {
            p.state = State.PATH;
        } else if (p.buffer.isEmpty()) {
            p.url.host = "";
            if (p.override != null) {
                return Step.SUCCESS;
            }
            p.state = State.PATH_START;
        } else {
            var parsed = UrlHost.parse(p.buffer.toString(), !p.special());
            if (parsed == null) {
                return Step.FAILURE;
            }
            if ("localhost".equals(parsed)) {
                parsed = "";
            }
            p.url.host = parsed;
            if (p.override != null) {
                return Step.SUCCESS;
            }
            p.buffer.setLength(0);
            p.state = State.PATH_START;
        }
        return Step.CONTINUE;
    }

    static Step pathStart(UrlParser p, int c) {
        if (p.special()) {
            p.state = State.PATH;
            if (c != '/' && c != '\\') {
                p.pointer--;
            }
        } else if (p.override == null && c == '?') {
            p.url.query = "";
            p.state = State.QUERY;
        } else if (p.override == null && c == '#') {
            p.url.fragment = "";
            p.state = State.FRAGMENT;
        } else if (c != EOF) {
            p.state = State.PATH;
            if (c != '/') {
                p.pointer--;
            }
        } else if (p.override != null && p.url.host == null) {
            p.url.path.add("");
        }
        return Step.CONTINUE;
    }

    static Step path(UrlParser p, int c) {
        final var slash = c == '/' || p.special() && c == '\\';
        if (c == EOF || slash || p.override == null && (c == '?' || c == '#')) {
            final var segment = p.buffer.toString();
            if (isDoubleDot(segment)) {
                p.url.shortenPath();
                if (!slash) {
                    p.url.path.add("");
                }
            } else if (isSingleDot(segment) && !slash) {
                p.url.path.add("");
            } else if (!isSingleDot(segment)) {
                if ("file".equals(p.url.scheme) && p.url.path.isEmpty() && isDriveLetter(segment)) {
                    p.url.path.add(segment.charAt(0) + ":");
                } else {
                    p.url.path.add(segment);
                }
            }
            p.buffer.setLength(0);
            if (c == '?') {
                p.url.query = "";
                p.state = State.QUERY;
            } else if (c == '#') {
                p.url.fragment = "";
                p.state = State.FRAGMENT;
            }
        } else {
            Percent.encode(p.buffer, c, Percent.PATH);
        }
        return Step.CONTINUE;
    }

    static Step opaquePath(UrlParser p, int c) {
        if (c == '?') {
            p.url.query = "";
            p.state = State.QUERY;
        } else if (c == '#') {
            p.url.fragment = "";
            p.state = State.FRAGMENT;
        } else if (c != EOF) {
            final var out = new StringBuilder(p.url.opaquePath);
            Percent.encode(out, c, Percent.C0_CONTROL);
            p.url.opaquePath = out.toString();
        }
        return Step.CONTINUE;
    }

    static Step query(UrlParser p, int c) {
        if (p.override == null && c == '#' || c == EOF) {
            p.url.query = p.url.query
                    + Percent.encode(p.buffer.toString(), p.special() ? Percent.SPECIAL_QUERY : Percent.QUERY);
            p.buffer.setLength(0);
            if (c == '#') {
                p.url.fragment = "";
                p.state = State.FRAGMENT;
            }
        } else {
            p.buffer.appendCodePoint(c);
        }
        return Step.CONTINUE;
    }

    static boolean startsWithDriveLetter(UrlParser p, int at) {
        final var first = at < p.input.length ? p.input[at] : EOF;
        final var second = at + 1 < p.input.length ? p.input[at + 1] : EOF;
        final var third = at + 2 < p.input.length ? p.input[at + 2] : EOF;
        return isAlpha(first) && (second == ':' || second == '|')
                && (third == EOF || third == '/' || third == '\\' || third == '?' || third == '#');
    }

    static boolean isDriveLetter(String segment) {
        return segment.length() == 2 && isAlpha(segment.charAt(0))
                && (segment.charAt(1) == ':' || segment.charAt(1) == '|');
    }

    static boolean isNormalizedDriveLetter(String segment) {
        return isDriveLetter(segment) && segment.charAt(1) == ':';
    }

    static boolean isSingleDot(String segment) {
        return ".".equals(segment) || "%2e".equals(segment.toLowerCase(Locale.ROOT));
    }

    static boolean isDoubleDot(String segment) {
        return switch (segment.toLowerCase(Locale.ROOT)) {
            case "..", ".%2e", "%2e.", "%2e%2e" -> true;
            default -> false;
        };
    }
}
