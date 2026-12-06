package org.ccg.mpp.utils;

import java.util.Locale;
import java.util.regex.Pattern;

public record ProxyAddress(String host, int port) {
    @SuppressWarnings("HttpUrlsUsage")
    private static final String HTTP = "http://";
    private static final int MAX_PORT = 65_535;
    private static final Pattern HOST = Pattern.compile(
            "\\[[0-9A-Fa-f:.]+]|[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*");
    private static final Pattern PORT = Pattern.compile("[0-9]{1,5}");

    public static ProxyAddress parse(String value) {
        if (value == null) {
            return null;
        }
        var text = value.trim();
        if (text.toLowerCase(Locale.ROOT).startsWith(HTTP)) {
            text = text.substring(HTTP.length());
        }
        if (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        final var colon = text.lastIndexOf(':');
        if (colon <= 0) {
            return null;
        }
        final var host = text.substring(0, colon);
        final var port = text.substring(colon + 1);
        if (!HOST.matcher(host).matches() || !PORT.matcher(port).matches()) {
            return null;
        }
        final var number = Integer.parseInt(port);
        if (number < 1 || number > MAX_PORT) {
            return null;
        }
        return new ProxyAddress(host.startsWith("[") ? host.substring(1, host.length() - 1) : host, number);
    }
}
