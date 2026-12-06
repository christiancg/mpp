package org.ccg.mpp.simplejs.builtins.subtle;

import java.math.BigInteger;

record KeyAlgorithm(String name, String hash, Integer length, String namedCurve, Integer modulusLength,
        BigInteger publicExponent) {

    static KeyAlgorithm named(String name) {
        return new KeyAlgorithm(name, null, null, null, null, null);
    }

    static KeyAlgorithm secret(String name, int lengthBits) {
        return new KeyAlgorithm(name, null, lengthBits, null, null, null);
    }

    static KeyAlgorithm hmac(String hash, int lengthBits) {
        return new KeyAlgorithm("HMAC", hash, lengthBits, null, null, null);
    }

    static KeyAlgorithm curve(String name, String namedCurve) {
        return new KeyAlgorithm(name, null, null, namedCurve, null, null);
    }

    static KeyAlgorithm rsa(String name, int modulusLength, BigInteger publicExponent, String hash) {
        return new KeyAlgorithm(name, hash, null, null, modulusLength, publicExponent);
    }
}
