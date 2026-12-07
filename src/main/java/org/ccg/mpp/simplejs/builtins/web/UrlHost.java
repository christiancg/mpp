package org.ccg.mpp.simplejs.builtins.web;

import java.math.BigInteger;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class UrlHost {
    private static final String FORBIDDEN_HOST = "\u0000\t\n\r #/:<>?@[\\]^|";
    private static final int IPV6_PIECES = 8;
    private static final int OCTET = 256;
    private static final int MAX_OCTET = 255;
    private static final int HEX_RADIX = 16;
    private static final int OCTAL_RADIX = 8;
    private static final int DECIMAL_RADIX = 10;
    private static final long MAX_IPV4 = 0xFFFF_FFFFL;

    private UrlHost() {
    }

    static String parse(String input, boolean opaque) {
        if (input.startsWith("[")) {
            if (!input.endsWith("]")) {
                return null;
            }
            final var address = ipv6(input.substring(1, input.length() - 1));
            return address == null ? null : "[" + serializeIpv6(address) + "]";
        }
        if (opaque) {
            for (var i = 0; i < input.length(); i++) {
                if (FORBIDDEN_HOST.indexOf(input.charAt(i)) >= 0) {
                    return null;
                }
            }
            return Percent.encode(input, Percent.C0_CONTROL);
        }
        final var domain = new String(Percent.decode(input), StandardCharsets.UTF_8);
        final var ascii = toAscii(domain);
        if (ascii == null || ascii.isEmpty() || forbiddenDomain(ascii)) {
            return null;
        }
        if (endsInNumber(ascii)) {
            final var ipv4 = ipv4(ascii);
            return ipv4 < 0 ? null : serializeIpv4(ipv4);
        }
        return ascii;
    }

    private static String toAscii(String domain) {
        if (domain.chars().allMatch(c -> c < 0x80)) {
            return domain.toLowerCase(Locale.ROOT);
        }
        try {
            return IDN.toASCII(domain, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static boolean forbiddenDomain(String ascii) {
        for (var i = 0; i < ascii.length(); i++) {
            final var c = ascii.charAt(i);
            if (FORBIDDEN_HOST.indexOf(c) >= 0 || c < 0x20 || c == '%' || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static List<String> labels(String ascii) {
        final var parts = new ArrayList<>(Arrays.asList(ascii.split("\\.", -1)));
        if (parts.size() > 1 && parts.getLast().isEmpty()) {
            parts.removeLast();
        }
        return parts;
    }

    private static boolean endsInNumber(String ascii) {
        final var parts = labels(ascii);
        final var last = parts.getLast();
        if (!last.isEmpty() && last.chars().allMatch(Character::isDigit)) {
            return true;
        }
        return number(last) != null;
    }

    private static BigInteger number(String part) {
        if (part.isEmpty()) {
            return null;
        }
        var digits = part;
        var radix = DECIMAL_RADIX;
        if (digits.length() >= 2 && (digits.startsWith("0x") || digits.startsWith("0X"))) {
            digits = digits.substring(2);
            radix = HEX_RADIX;
        } else if (digits.length() >= 2 && digits.charAt(0) == '0') {
            digits = digits.substring(1);
            radix = OCTAL_RADIX;
        }
        if (digits.isEmpty()) {
            return BigInteger.ZERO;
        }
        final var finalRadix = radix;
        if (!digits.chars().allMatch(c -> Character.digit(c, finalRadix) >= 0)) {
            return null;
        }
        return new BigInteger(digits, radix);
    }

    private static long ipv4(String ascii) {
        final var parts = labels(ascii);
        if (parts.size() > 4) {
            return -1;
        }
        final var numbers = new ArrayList<BigInteger>();
        for (final var part : parts) {
            final var value = number(part);
            if (value == null) {
                return -1;
            }
            numbers.add(value);
        }
        for (var i = 0; i < numbers.size() - 1; i++) {
            if (numbers.get(i).compareTo(BigInteger.valueOf(MAX_OCTET)) > 0) {
                return -1;
            }
        }
        final var last = numbers.getLast();
        if (last.compareTo(BigInteger.valueOf(OCTET).pow(5 - numbers.size())) >= 0) {
            return -1;
        }
        var address = last.longValue();
        for (var i = 0; i < numbers.size() - 1; i++) {
            address += numbers.get(i).longValue() << (Byte.SIZE * (3 - i));
        }
        return address & MAX_IPV4;
    }

    private static String serializeIpv4(long address) {
        return (address >>> 24) + "." + (address >>> 16 & MAX_OCTET) + "." + (address >>> 8 & MAX_OCTET) + "."
                + (address & MAX_OCTET);
    }

    static int[] ipv6(String input) {
        final var address = new int[IPV6_PIECES];
        final var cps = input.codePoints().toArray();
        var pieceIndex = 0;
        var compress = -1;
        var pointer = 0;
        if (at(cps, pointer) == ':') {
            if (at(cps, pointer + 1) != ':') {
                return null;
            }
            pointer += 2;
            compress = ++pieceIndex;
        }
        while (at(cps, pointer) != -1) {
            if (pieceIndex == IPV6_PIECES) {
                return null;
            }
            if (at(cps, pointer) == ':') {
                if (compress != -1) {
                    return null;
                }
                pointer++;
                compress = ++pieceIndex;
                continue;
            }
            var value = 0;
            var length = 0;
            while (length < 4 && Character.digit(at(cps, pointer), HEX_RADIX) >= 0 && at(cps, pointer) < 0x80) {
                value = value * HEX_RADIX + Character.digit(at(cps, pointer), HEX_RADIX);
                pointer++;
                length++;
            }
            if (at(cps, pointer) == '.') {
                if (length == 0 || pieceIndex > IPV6_PIECES - 2) {
                    return null;
                }
                pointer -= length;
                return embeddedIpv4(cps, pointer, address, pieceIndex, compress);
            }
            if (at(cps, pointer) == ':') {
                pointer++;
                if (at(cps, pointer) == -1) {
                    return null;
                }
            } else if (at(cps, pointer) != -1) {
                return null;
            }
            address[pieceIndex++] = value;
        }
        return compressed(address, pieceIndex, compress);
    }

    private static int[] embeddedIpv4(int[] cps, int start, int[] address, int startPiece, int compress) {
        var pointer = start;
        var pieceIndex = startPiece;
        var numbersSeen = 0;
        while (at(cps, pointer) != -1) {
            var piece = -1;
            if (numbersSeen > 0) {
                if (at(cps, pointer) == '.' && numbersSeen < 4) {
                    pointer++;
                } else {
                    return null;
                }
            }
            if (!isDigit(at(cps, pointer))) {
                return null;
            }
            while (isDigit(at(cps, pointer))) {
                final var number = at(cps, pointer) - '0';
                if (piece == -1) {
                    piece = number;
                } else if (piece == 0) {
                    return null;
                } else {
                    piece = piece * DECIMAL_RADIX + number;
                }
                if (piece > MAX_OCTET) {
                    return null;
                }
                pointer++;
            }
            address[pieceIndex] = address[pieceIndex] * OCTET + piece;
            numbersSeen++;
            if (numbersSeen == 2 || numbersSeen == 4) {
                pieceIndex++;
            }
        }
        return numbersSeen == 4 ? compressed(address, pieceIndex, compress) : null;
    }

    private static int[] compressed(int[] address, int pieces, int compress) {
        if (compress == -1) {
            return pieces == IPV6_PIECES ? address : null;
        }
        var swaps = pieces - compress;
        var pieceIndex = IPV6_PIECES - 1;
        while (pieceIndex != 0 && swaps > 0) {
            final var other = compress + swaps - 1;
            final var held = address[pieceIndex];
            address[pieceIndex] = address[other];
            address[other] = held;
            pieceIndex--;
            swaps--;
        }
        return address;
    }

    private static String serializeIpv6(int[] address) {
        var bestStart = -1;
        var bestLength = 1;
        for (var i = 0; i < IPV6_PIECES; i++) {
            var length = 0;
            while (i + length < IPV6_PIECES && address[i + length] == 0) {
                length++;
            }
            if (length > bestLength) {
                bestStart = i;
                bestLength = length;
            }
        }
        final var out = new StringBuilder();
        var ignore0 = false;
        for (var i = 0; i < IPV6_PIECES; i++) {
            if (ignore0 && address[i] == 0) {
                continue;
            }
            ignore0 = false;
            if (i == bestStart) {
                out.append(i == 0 ? "::" : ":");
                ignore0 = true;
                continue;
            }
            out.append(Integer.toHexString(address[i]));
            if (i != IPV6_PIECES - 1) {
                out.append(':');
            }
        }
        return out.toString();
    }

    private static int at(int[] cps, int index) {
        return index >= 0 && index < cps.length ? cps[index] : -1;
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }
}
