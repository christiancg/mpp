package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.web.UrlParser.EOF;
import static org.ccg.mpp.simplejs.builtins.web.UrlParser.isAlpha;

import java.util.List;
import java.util.Locale;
import org.ccg.mpp.simplejs.builtins.web.UrlParser.State;
import org.ccg.mpp.simplejs.builtins.web.UrlParser.Step;

final class UrlPaths {
    private UrlPaths() {
    }

    static Step file(UrlParser p, int c) {
        p.getUrl().setScheme("file");
        p.getUrl().setHost("");
        if (c == '/' || c == '\\') {
            p.setState(State.FILE_SLASH);
        } else if (p.getBase() != null && "file".equals(p.getBase().getScheme())) {
            p.getUrl().setHost(p.getBase().getHost());
            p.getUrl().setPath(p.getBase().getPath());
            p.getUrl().setQuery(p.getBase().getQuery());
            if (c == '?') {
                p.getUrl().setQuery("");
                p.setState(State.QUERY);
            } else if (c == '#') {
                p.getUrl().setFragment("");
                p.setState(State.FRAGMENT);
            } else if (c != EOF) {
                p.getUrl().setQuery(null);
                if (startsWithDriveLetter(p, p.getPointer())) {
                    p.getUrl().setPath(List.of());
                } else {
                    p.getUrl().shortenPath();
                }
                p.setState(State.PATH);
                p.stepBack();
            }
        } else {
            p.setState(State.PATH);
            p.stepBack();
        }
        return Step.CONTINUE;
    }

    static void fileSlash(UrlParser p, int c) {
        if (c == '/' || c == '\\') {
            p.setState(State.FILE_HOST);
            return;
        }
        if (p.getBase() != null && "file".equals(p.getBase().getScheme())) {
            p.getUrl().setHost(p.getBase().getHost());
            if (!startsWithDriveLetter(p, p.getPointer()) && !p.getBase().getPath().isEmpty()
                    && isNormalizedDriveLetter(p.getBase().getPath().getFirst())) {
                p.getUrl().appendPathSegment(p.getBase().getPath().getFirst());
            }
        }
        p.setState(State.PATH);
        p.stepBack();
    }

    static Step fileHost(UrlParser p, int c) {
        if (c != EOF && c != '/' && c != '\\' && c != '?' && c != '#') {
            p.getBuffer().appendCodePoint(c);
            return Step.CONTINUE;
        }
        p.stepBack();
        if (!p.hasOverride() && isDriveLetter(p.getBuffer().toString())) {
            p.setState(State.PATH);
        } else if (p.getBuffer().isEmpty()) {
            p.getUrl().setHost("");
            if (p.hasOverride()) {
                return Step.SUCCESS;
            }
            p.setState(State.PATH_START);
        } else {
            var parsed = UrlHost.parse(p.getBuffer().toString(), !p.special());
            if (parsed == null) {
                return Step.FAILURE;
            }
            if ("localhost".equals(parsed)) {
                parsed = "";
            }
            p.getUrl().setHost(parsed);
            if (p.hasOverride()) {
                return Step.SUCCESS;
            }
            p.getBuffer().setLength(0);
            p.setState(State.PATH_START);
        }
        return Step.CONTINUE;
    }

    static Step pathStart(UrlParser p, int c) {
        if (p.special()) {
            p.setState(State.PATH);
            if (c != '/' && c != '\\') {
                p.stepBack();
            }
        } else if (!p.hasOverride() && c == '?') {
            p.getUrl().setQuery("");
            p.setState(State.QUERY);
        } else if (!p.hasOverride() && c == '#') {
            p.getUrl().setFragment("");
            p.setState(State.FRAGMENT);
        } else if (c != EOF) {
            p.setState(State.PATH);
            if (c != '/') {
                p.stepBack();
            }
        } else if (p.hasOverride() && p.getUrl().getHost() == null) {
            p.getUrl().appendPathSegment("");
        }
        return Step.CONTINUE;
    }

    static Step path(UrlParser p, int c) {
        final var slash = c == '/' || p.special() && c == '\\';
        if (c == EOF || slash || !p.hasOverride() && (c == '?' || c == '#')) {
            final var segment = p.getBuffer().toString();
            if (isDoubleDot(segment)) {
                p.getUrl().shortenPath();
                if (!slash) {
                    p.getUrl().appendPathSegment("");
                }
            } else if (isSingleDot(segment) && !slash) {
                p.getUrl().appendPathSegment("");
            } else if (!isSingleDot(segment)) {
                if ("file".equals(p.getUrl().getScheme()) && p.getUrl().getPath().isEmpty() && isDriveLetter(segment)) {
                    p.getUrl().appendPathSegment(segment.charAt(0) + ":");
                } else {
                    p.getUrl().appendPathSegment(segment);
                }
            }
            p.getBuffer().setLength(0);
            if (c == '?') {
                p.getUrl().setQuery("");
                p.setState(State.QUERY);
            } else if (c == '#') {
                p.getUrl().setFragment("");
                p.setState(State.FRAGMENT);
            }
        } else {
            Percent.encode(p.getBuffer(), c, Percent.PATH);
        }
        return Step.CONTINUE;
    }

    static Step opaquePath(UrlParser p, int c) {
        if (c == '?') {
            p.getUrl().setQuery("");
            p.setState(State.QUERY);
        } else if (c == '#') {
            p.getUrl().setFragment("");
            p.setState(State.FRAGMENT);
        } else if (c != EOF) {
            final var out = new StringBuilder(p.getUrl().getOpaquePath());
            Percent.encode(out, c, Percent.C0_CONTROL);
            p.getUrl().setOpaquePath(out.toString());
        }
        return Step.CONTINUE;
    }

    static Step query(UrlParser p, int c) {
        if (!p.hasOverride() && c == '#' || c == EOF) {
            p.getUrl().setQuery(p.getUrl().getQuery()
                    + Percent.encode(p.getBuffer().toString(), p.special() ? Percent.SPECIAL_QUERY : Percent.QUERY));
            p.getBuffer().setLength(0);
            if (c == '#') {
                p.getUrl().setFragment("");
                p.setState(State.FRAGMENT);
            }
        } else {
            p.getBuffer().appendCodePoint(c);
        }
        return Step.CONTINUE;
    }

    static boolean startsWithDriveLetter(UrlParser p, int at) {
        final var first = p.codePointAt(at);
        final var second = p.codePointAt(at + 1);
        final var third = p.codePointAt(at + 2);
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
