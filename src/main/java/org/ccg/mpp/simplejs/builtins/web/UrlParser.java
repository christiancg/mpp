package org.ccg.mpp.simplejs.builtins.web;

final class UrlParser {
    static final int EOF = -1;

    enum Step {
        CONTINUE, SUCCESS, FAILURE
    }

    enum State {
        SCHEME_START, SCHEME, NO_SCHEME, SPECIAL_RELATIVE_OR_AUTHORITY, PATH_OR_AUTHORITY, RELATIVE, RELATIVE_SLASH, SPECIAL_AUTHORITY_SLASHES, SPECIAL_AUTHORITY_IGNORE_SLASHES, AUTHORITY, HOST, HOSTNAME, PORT, FILE, FILE_SLASH, FILE_HOST, PATH_START, PATH, OPAQUE_PATH, QUERY, FRAGMENT
    }

    private final int[] input;
    private final UrlState base;
    private final UrlState url;
    private final State override;
    @SuppressWarnings("PMD.AvoidStringBufferField")
    private final StringBuilder buffer = new StringBuilder();
    private State state;
    private int pointer;
    private boolean atSignSeen;
    private boolean insideBrackets;
    private boolean passwordTokenSeen;

    private UrlParser(String text, UrlState base, UrlState url, State override) {
        this.input = text.codePoints().toArray();
        this.base = base;
        this.url = url;
        this.override = override;
        this.state = override == null ? State.SCHEME_START : override;
    }

    static UrlState parse(String text, UrlState base) {
        final var trimmed = trimControlAndSpace(text);
        final var url = new UrlState();
        return new UrlParser(removeTabsAndNewlines(trimmed), base, url, null).run() ? url : null;
    }

    UrlState getUrl() {
        return url;
    }

    UrlState getBase() {
        return base;
    }

    boolean hasOverride() {
        return override != null;
    }

    void setState(State next) {
        state = next;
    }

    int getPointer() {
        return pointer;
    }

    void stepBack() {
        pointer--;
    }

    StringBuilder getBuffer() {
        return buffer;
    }

    int codePointAt(int index) {
        return index < input.length ? input[index] : EOF;
    }

    static boolean setter(String text, UrlState url, State override) {
        final var working = url.copy();
        if (!new UrlParser(removeTabsAndNewlines(text), null, working, override).run()) {
            return false;
        }
        url.assign(working);
        return true;
    }

    private static String trimControlAndSpace(String text) {
        var start = 0;
        var end = text.length();
        while (start < end && text.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && text.charAt(end - 1) <= ' ') {
            end--;
        }
        return text.substring(start, end);
    }

    private static String removeTabsAndNewlines(String text) {
        return text.replaceAll("[\\t\\n\\r]", "");
    }

    private int c() {
        return pointer < input.length ? input[pointer] : EOF;
    }

    private int peek() {
        return pointer + 1 < input.length ? input[pointer + 1] : EOF;
    }

    boolean special() {
        return url.special();
    }

    private boolean authorityEnd(int c) {
        return c == EOF || c == '/' || c == '?' || c == '#' || special() && c == '\\';
    }

    private boolean run() {
        for (pointer = 0; pointer <= input.length; pointer++) {
            final var outcome = step(c());
            if (outcome != Step.CONTINUE) {
                return outcome == Step.SUCCESS;
            }
        }
        return true;
    }

    private Step step(int c) {
        return switch (state) {
            case SCHEME_START -> schemeStart(c);
            case SCHEME -> scheme(c);
            case NO_SCHEME -> noScheme(c);
            case SPECIAL_RELATIVE_OR_AUTHORITY -> {
                state = c == '/' && peek() == '/' ? State.SPECIAL_AUTHORITY_IGNORE_SLASHES : State.RELATIVE;
                pointer += state == State.RELATIVE ? -1 : 1;
                yield Step.CONTINUE;
            }
            case PATH_OR_AUTHORITY -> {
                state = c == '/' ? State.AUTHORITY : State.PATH;
                if (c != '/') {
                    pointer--;
                }
                yield Step.CONTINUE;
            }
            case RELATIVE -> {
                relative(c);
                yield Step.CONTINUE;
            }
            case RELATIVE_SLASH -> relativeSlash(c);
            case SPECIAL_AUTHORITY_SLASHES -> {
                state = State.SPECIAL_AUTHORITY_IGNORE_SLASHES;
                pointer += c == '/' && peek() == '/' ? 1 : -1;
                yield Step.CONTINUE;
            }
            case SPECIAL_AUTHORITY_IGNORE_SLASHES -> {
                if (c != '/' && c != '\\') {
                    state = State.AUTHORITY;
                    pointer--;
                }
                yield Step.CONTINUE;
            }
            case AUTHORITY -> authority(c);
            case HOST, HOSTNAME -> host(c);
            case PORT -> port(c);
            case FILE -> UrlPaths.file(this, c);
            case FILE_SLASH -> {
                UrlPaths.fileSlash(this, c);
                yield Step.CONTINUE;
            }
            case FILE_HOST -> UrlPaths.fileHost(this, c);
            case PATH_START -> UrlPaths.pathStart(this, c);
            case PATH -> UrlPaths.path(this, c);
            case OPAQUE_PATH -> UrlPaths.opaquePath(this, c);
            case QUERY -> UrlPaths.query(this, c);
            case FRAGMENT -> {
                if (c != EOF) {
                    final var out = new StringBuilder(url.getFragment());
                    Percent.encode(out, c, Percent.FRAGMENT);
                    url.setFragment(out.toString());
                }
                yield Step.CONTINUE;
            }
        };
    }

    private Step schemeStart(int c) {
        if (isAlpha(c)) {
            buffer.appendCodePoint(Character.toLowerCase(c));
            state = State.SCHEME;
        } else if (override == null) {
            state = State.NO_SCHEME;
            pointer--;
        } else {
            return Step.FAILURE;
        }
        return Step.CONTINUE;
    }

    private Step scheme(int c) {
        if (isAlpha(c) || isDigit(c) || c == '+' || c == '-' || c == '.') {
            buffer.appendCodePoint(Character.toLowerCase(c));
            return Step.CONTINUE;
        }
        if (c != ':') {
            if (override != null) {
                return Step.FAILURE;
            }
            buffer.setLength(0);
            state = State.NO_SCHEME;
            pointer = -1;
            return Step.CONTINUE;
        }
        final var candidate = buffer.toString();
        if (override != null) {
            if (UrlState.isSpecial(url.getScheme()) != UrlState.isSpecial(candidate)
                    || (url.includesCredentials() || url.getPort() != null) && "file".equals(candidate)
                    || "file".equals(url.getScheme()) && "".equals(url.getHost())) {
                return Step.SUCCESS;
            }
        }
        url.setScheme(candidate);
        if (override != null) {
            if (url.getPort() != null && url.getPort().equals(UrlState.defaultPort(url.getScheme()))) {
                url.setPort(null);
            }
            return Step.SUCCESS;
        }
        buffer.setLength(0);
        if ("file".equals(url.getScheme())) {
            state = State.FILE;
        } else if (special() && base != null && base.getScheme().equals(url.getScheme())) {
            state = State.SPECIAL_RELATIVE_OR_AUTHORITY;
        } else if (special()) {
            state = State.SPECIAL_AUTHORITY_SLASHES;
        } else if (peek() == '/') {
            state = State.PATH_OR_AUTHORITY;
            pointer++;
        } else {
            url.setOpaquePath("");
            state = State.OPAQUE_PATH;
        }
        return Step.CONTINUE;
    }

    private Step noScheme(int c) {
        if (base == null || base.getOpaquePath() != null && c != '#') {
            return Step.FAILURE;
        }
        if (base.getOpaquePath() != null) {
            url.setScheme(base.getScheme());
            url.setOpaquePath(base.getOpaquePath());
            url.setQuery(base.getQuery());
            url.setFragment("");
            state = State.FRAGMENT;
        } else {
            state = "file".equals(base.getScheme()) ? State.FILE : State.RELATIVE;
            pointer--;
        }
        return Step.CONTINUE;
    }

    private void relative(int c) {
        url.setScheme(base.getScheme());
        if (c == '/' || special() && c == '\\') {
            state = State.RELATIVE_SLASH;
            return;
        }
        copyAuthority();
        url.setPath(base.getPath());
        url.setQuery(base.getQuery());
        if (c == '?') {
            url.setQuery("");
            state = State.QUERY;
        } else if (c == '#') {
            url.setFragment("");
            state = State.FRAGMENT;
        } else if (c != EOF) {
            url.setQuery(null);
            url.shortenPath();
            state = State.PATH;
            pointer--;
        }
    }

    private Step relativeSlash(int c) {
        if (special() && (c == '/' || c == '\\')) {
            state = State.SPECIAL_AUTHORITY_IGNORE_SLASHES;
        } else if (c == '/') {
            state = State.AUTHORITY;
        } else {
            copyAuthority();
            state = State.PATH;
            pointer--;
        }
        return Step.CONTINUE;
    }

    private void copyAuthority() {
        url.setUsername(base.getUsername());
        url.setPassword(base.getPassword());
        url.setHost(base.getHost());
        url.setPort(base.getPort());
    }

    private Step authority(int c) {
        if (c == '@') {
            if (atSignSeen) {
                buffer.insert(0, "%40");
            }
            atSignSeen = true;
            final var userinfo = new StringBuilder[]{new StringBuilder(url.getUsername()),
                    new StringBuilder(url.getPassword())};
            buffer.codePoints().forEach(cp -> {
                if (cp == ':' && !passwordTokenSeen) {
                    passwordTokenSeen = true;
                } else {
                    Percent.encode(userinfo[passwordTokenSeen ? 1 : 0], cp, Percent.USERINFO);
                }
            });
            url.setUsername(userinfo[0].toString());
            url.setPassword(userinfo[1].toString());
            buffer.setLength(0);
        } else if (authorityEnd(c)) {
            if (atSignSeen && buffer.isEmpty()) {
                return Step.FAILURE;
            }
            pointer -= buffer.codePointCount(0, buffer.length()) + 1;
            buffer.setLength(0);
            state = State.HOST;
        } else {
            buffer.appendCodePoint(c);
        }
        return Step.CONTINUE;
    }

    private Step host(int c) {
        if (override != null && "file".equals(url.getScheme())) {
            pointer--;
            state = State.FILE_HOST;
            return Step.CONTINUE;
        }
        if (c == ':' && !insideBrackets) {
            if (buffer.isEmpty() || override == State.HOSTNAME) {
                return Step.FAILURE;
            }
            final var parsed = UrlHost.parse(buffer.toString(), !special());
            if (parsed == null) {
                return Step.FAILURE;
            }
            url.setHost(parsed);
            buffer.setLength(0);
            state = State.PORT;
            return Step.CONTINUE;
        }
        if (authorityEnd(c)) {
            pointer--;
            if (special() && buffer.isEmpty()) {
                return Step.FAILURE;
            }
            if (override != null && buffer.isEmpty() && (url.includesCredentials() || url.getPort() != null)) {
                return Step.FAILURE;
            }
            final var parsed = UrlHost.parse(buffer.toString(), !special());
            if (parsed == null) {
                return Step.FAILURE;
            }
            url.setHost(parsed);
            buffer.setLength(0);
            state = State.PATH_START;
            return override != null ? Step.SUCCESS : Step.CONTINUE;
        }
        if (c == '[') {
            insideBrackets = true;
        } else if (c == ']') {
            insideBrackets = false;
        }
        buffer.appendCodePoint(c);
        return Step.CONTINUE;
    }

    private Step port(int c) {
        if (isDigit(c)) {
            buffer.appendCodePoint(c);
            return Step.CONTINUE;
        }
        if (!authorityEnd(c) && override == null) {
            return Step.FAILURE;
        }
        if (!buffer.isEmpty()) {
            final var digits = buffer.toString().replaceFirst("^0+(?=.)", "");
            if (digits.length() > 5 || Integer.parseInt(digits) > 65_535) {
                return Step.FAILURE;
            }
            final var port = Integer.parseInt(digits);
            url.setPort(Integer.valueOf(port).equals(UrlState.defaultPort(url.getScheme())) ? null : port);
            buffer.setLength(0);
        }
        if (override != null) {
            return Step.SUCCESS;
        }
        state = State.PATH_START;
        pointer--;
        return Step.CONTINUE;
    }

    static boolean isAlpha(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }
}
