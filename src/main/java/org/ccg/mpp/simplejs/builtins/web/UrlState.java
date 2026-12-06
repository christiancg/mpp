package org.ccg.mpp.simplejs.builtins.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class UrlState {
    private static final Map<String, Integer> SPECIAL_PORTS = Map.of("http", 80, "https", 443, "ws", 80, "wss", 443,
            "ftp", 21);

    String scheme = "";
    String username = "";
    String password = "";
    String host;
    Integer port;
    List<String> path = new ArrayList<>();
    String opaquePath;
    String query;
    String fragment;
    SearchParams searchParams;

    static boolean isSpecial(String scheme) {
        return SPECIAL_PORTS.containsKey(scheme) || "file".equals(scheme);
    }

    static Integer defaultPort(String scheme) {
        return SPECIAL_PORTS.get(scheme);
    }

    boolean special() {
        return isSpecial(scheme);
    }

    boolean includesCredentials() {
        return !username.isEmpty() || !password.isEmpty();
    }

    boolean cannotHaveCredentialsOrPort() {
        return host == null || host.isEmpty() || "file".equals(scheme);
    }

    UrlState copy() {
        final var copy = new UrlState();
        copy.assign(this);
        return copy;
    }

    void assign(UrlState other) {
        scheme = other.scheme;
        username = other.username;
        password = other.password;
        host = other.host;
        port = other.port;
        path = new ArrayList<>(other.path);
        opaquePath = other.opaquePath;
        query = other.query;
        fragment = other.fragment;
    }

    void shortenPath() {
        if ("file".equals(scheme) && path.size() == 1 && UrlPaths.isNormalizedDriveLetter(path.getFirst())) {
            return;
        }
        if (!path.isEmpty()) {
            path.removeLast();
        }
    }

    String pathname() {
        if (opaquePath != null) {
            return opaquePath;
        }
        final var out = new StringBuilder();
        for (final var segment : path) {
            out.append('/').append(segment);
        }
        return out.toString();
    }

    String hostWithPort() {
        if (host == null) {
            return "";
        }
        return port == null ? host : host + ":" + port;
    }

    String origin() {
        if (special() && !"file".equals(scheme)) {
            return scheme + "://" + hostWithPort();
        }
        if ("blob".equals(scheme)) {
            final var inner = UrlParser.parse(pathname(), null);
            if (inner != null && ("http".equals(inner.scheme) || "https".equals(inner.scheme))) {
                return inner.origin();
            }
        }
        return "null";
    }

    String href() {
        final var out = new StringBuilder(scheme).append(':');
        if (host != null) {
            out.append("//");
            if (includesCredentials()) {
                out.append(username);
                if (!password.isEmpty()) {
                    out.append(':').append(password);
                }
                out.append('@');
            }
            out.append(hostWithPort());
        } else if (opaquePath == null && path.size() > 1 && path.getFirst().isEmpty()) {
            out.append("/.");
        }
        out.append(pathname());
        if (query != null) {
            out.append('?').append(query);
        }
        if (fragment != null) {
            out.append('#').append(fragment);
        }
        return out.toString();
    }
}
