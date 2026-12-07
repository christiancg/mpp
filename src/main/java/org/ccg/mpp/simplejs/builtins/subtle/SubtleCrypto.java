package org.ccg.mpp.simplejs.builtins.subtle;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class SubtleCrypto {
    private static final List<String> FORMATS = List.of("raw", "spki", "pkcs8", "jwk");
    private static final JsObject.PropertyFlags MEMBER = new JsObject.PropertyFlags(true, true, true);

    private final InterpreterOps ops;
    private final Intrinsics intrinsics;
    private final EventLoop eventLoop;
    private final WebApis web;
    private JsNativeFunction keyConstructor;
    private JsObject keyPrototype;
    private JsNativeFunction subtleConstructor;
    private JsObject subtle;

    public SubtleCrypto(InterpreterOps ops, Intrinsics intrinsics, EventLoop eventLoop, WebApis web) {
        this.ops = ops;
        this.intrinsics = intrinsics;
        this.eventLoop = eventLoop;
        this.web = web;
    }

    public JsNativeFunction cryptoKeyConstructor() {
        if (keyConstructor == null) {
            keyPrototype = new JsObject();
            keyPrototype.setProto(intrinsics.proto(Proto.OBJECT));
            keyConstructor = illegalConstructor("CryptoKey", keyPrototype);
            getter("type", state -> new JsString(state.getType()));
            getter("extractable", state -> JsBoolean.of(state.isExtractable()));
            getter("algorithm", this::algorithmObject);
            getter("usages", this::usagesObject);
        }
        return keyConstructor;
    }

    public JsNativeFunction subtleCryptoConstructor() {
        if (subtleConstructor == null) {
            final var prototype = new JsObject();
            prototype.setProto(intrinsics.proto(Proto.OBJECT));
            subtleConstructor = illegalConstructor("SubtleCrypto", prototype);
            subtle = new JsObject();
            subtle.setProto(prototype);
            method(prototype, "digest", 2, args -> web.arrayBuffer(CryptoOperations
                    .digest(AlgorithmParams.normalize(arg(args, 0), "digest", ops).name(), buffer(arg(args, 1)), ops)));
            method(prototype, "generateKey", 3, this::generateKey);
            method(prototype, "importKey", 5, this::importKey);
            method(prototype, "exportKey", 2, this::exportKey);
            method(prototype, "sign", 3,
                    args -> web.arrayBuffer(CryptoOperations.sign(AlgorithmParams.normalize(arg(args, 0), "sign", ops),
                            key(arg(args, 1)), buffer(arg(args, 2)), ops)));
            method(prototype, "verify", 4,
                    args -> JsBoolean.of(CryptoOperations.verify(AlgorithmParams.normalize(arg(args, 0), "verify", ops),
                            key(arg(args, 1)), buffer(arg(args, 2)), buffer(arg(args, 3)), ops)));
            method(prototype, "encrypt", 3, args -> crypt(true, args));
            method(prototype, "decrypt", 3, args -> crypt(false, args));
            method(prototype, "deriveBits", 2, this::deriveBits);
            method(prototype, "deriveKey", 5, this::deriveKey);
            method(prototype, "wrapKey", 4, this::wrapKey);
            method(prototype, "unwrapKey", 7, this::unwrapKey);
        }
        return subtleConstructor;
    }

    public JsObject subtle() {
        subtleCryptoConstructor();
        return subtle;
    }

    private JsNativeFunction illegalConstructor(String name, JsObject prototype) {
        final var constructor = new JsNativeFunction(name, (_, _, _) -> {
            throw new TypeErrorException("Illegal constructor");
        });
        constructor.setLength(0);
        constructor.setPrototype(prototype);
        constructor.markConstructor();
        prototype.defineValue("constructor", constructor);
        prototype.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        prototype.setSymbol(JsSymbol.TO_STRING_TAG, new JsString(name));
        prototype.setSymbolFlags(JsSymbol.TO_STRING_TAG, JsObject.PropertyFlags.TAG);
        return constructor;
    }

    private void getter(String name, Function<CryptoKeyState, JsValue> read) {
        final var get = new JsNativeFunction("get " + name, (thisArg, _) -> read.apply(state(thisArg)));
        get.setLength(0);
        keyPrototype.defineAccessor(name, get, null);
        keyPrototype.setFlags(name, MEMBER);
    }

    private static CryptoKeyState state(JsValue value) {
        if (value instanceof JsObject object && object.getInternalSlot() instanceof CryptoKeyState state) {
            return state;
        }
        throw new TypeErrorException("Illegal invocation: not a CryptoKey");
    }

    private void method(JsObject prototype, String name, int length, Function<List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(name, (thisArg, args) -> promise(() -> {
            if (thisArg != subtle) {
                throw new TypeErrorException("Illegal invocation: not the SubtleCrypto object");
            }
            if (args.size() < length) {
                throw new TypeErrorException("Failed to execute '" + name + "' on 'SubtleCrypto': " + length
                        + " arguments required, but only " + args.size() + " present.");
            }
            return body.apply(args);
        }));
        function.setLength(length);
        prototype.defineValue(name, function);
        prototype.setFlags(name, MEMBER);
    }

    private JsValue promise(java.util.function.Supplier<JsValue> body) {
        final var promise = new JsPromise(eventLoop);
        try {
            promise.resolve(body.get());
        } catch (WebCryptoException failed) {
            promise.reject(web.domException(failed.getMessage(), failed.getDomName()));
        } catch (TypeErrorException invalid) {
            promise.reject(intrinsics.makeError("TypeError", invalid.getMessage()));
        } catch (RangeErrorException invalid) {
            promise.reject(intrinsics.makeError("RangeError", invalid.getMessage()));
        } catch (JsThrowException thrown) {
            promise.reject(thrown.getValue());
        }
        return promise;
    }

    private static byte[] buffer(JsValue value) {
        final var bytes = WebApis.bufferSource(value);
        if (bytes == null) {
            throw new TypeErrorException("Expected an ArrayBuffer, a TypedArray or a DataView");
        }
        return bytes;
    }

    private static CryptoKeyState key(JsValue value) {
        if (value instanceof JsObject object && object.getInternalSlot() instanceof CryptoKeyState state) {
            return state;
        }
        throw new TypeErrorException("Expected a CryptoKey");
    }

    private String format(JsValue value) {
        final var format = JsCoercion.toStr(value, ops);
        if (!FORMATS.contains(format)) {
            throw new TypeErrorException("Unsupported key format: " + format);
        }
        return format;
    }

    private List<String> usages(JsValue value) {
        if (!JsCoercion.isObject(value)) {
            throw new TypeErrorException("keyUsages must be an array of strings");
        }
        final var length = (long) JsCoercion.toNumber(ops.getMember(value, new JsString("length")), ops);
        final var usages = new ArrayList<String>();
        for (long index = 0; index < length; index++) {
            final var usage = JsCoercion.toStr(ops.getMember(value, new JsString(Long.toString(index))), ops);
            if (!KeyUsages.ALL.contains(usage)) {
                throw new TypeErrorException("Unknown key usage: " + usage);
            }
            if (!usages.contains(usage)) {
                usages.add(usage);
            }
            InterpreterOps.pace(ops, index);
        }
        return usages;
    }

    JsObject wrap(CryptoKeyState state) {
        cryptoKeyConstructor();
        final var object = new JsObject();
        object.setProto(keyPrototype);
        object.setInternalSlot(state);
        return object;
    }

    private JsValue generateKey(List<JsValue> args) {
        final var algorithm = AlgorithmParams.normalize(arg(args, 0), "generateKey", ops);
        final var generated = KeyGeneration.generate(algorithm, JsCoercion.toBoolean(arg(args, 1)),
                usages(arg(args, 2)), ops);
        if (generated.secret() != null) {
            return wrap(generated.secret());
        }
        final var pair = plain();
        pair.defineValue("publicKey", wrap(generated.publicKey()));
        pair.defineValue("privateKey", wrap(generated.privateKey()));
        return pair;
    }

    private JsValue importKey(List<JsValue> args) {
        final var format = format(arg(args, 0));
        final var algorithm = AlgorithmParams.normalize(arg(args, 2), "importKey", ops);
        return wrap(KeyImport.importKey(format, arg(args, 1), algorithm, JsCoercion.toBoolean(arg(args, 3)),
                usages(arg(args, 4)), ops));
    }

    private JsValue exportKey(List<JsValue> args) {
        final var format = format(arg(args, 0));
        final var state = key(arg(args, 1));
        if ("jwk".equals(format)) {
            return jwkObject(KeyExport.jwk(state));
        }
        return web.arrayBuffer(KeyExport.bytes(format, state));
    }

    private JsValue crypt(boolean encrypt, List<JsValue> args) {
        final var algorithm = AlgorithmParams.normalize(arg(args, 0), encrypt ? "encrypt" : "decrypt", ops);
        return web
                .arrayBuffer(CryptoOperations.crypt(encrypt, algorithm, key(arg(args, 1)), buffer(arg(args, 2)), ops));
    }

    private JsValue deriveBits(List<JsValue> args) {
        final var algorithm = AlgorithmParams.normalize(arg(args, 0), "deriveBits", ops);
        final var lengthValue = arg(args, 2);
        final Long length = lengthValue instanceof JsUndefined || lengthValue instanceof JsNull
                ? null
                : (long) JsCoercion.toNumber(lengthValue, ops);
        return web.arrayBuffer(CryptoOperations.deriveBits(algorithm, key(arg(args, 1)), length, ops));
    }

    private JsValue deriveKey(List<JsValue> args) {
        final var algorithm = AlgorithmParams.normalize(arg(args, 0), "deriveBits", ops);
        final var base = key(arg(args, 1));
        final var derivedType = AlgorithmParams.normalize(arg(args, 2), "importKey", ops);
        final var lengthBits = keyLength(AlgorithmParams.normalize(arg(args, 2), "get key length", ops));
        final var extractable = JsCoercion.toBoolean(arg(args, 3));
        final var usages = usages(arg(args, 4));
        base.requireUsage("deriveKey", algorithm.name());
        final var bits = CryptoOperations.derive(algorithm, base, lengthBits, ops);
        return wrap(KeyImport.importRaw(bits, derivedType, extractable, usages));
    }

    private static Long keyLength(AlgorithmParams derivedType) {
        final var name = derivedType.name();
        if (AlgorithmParams.AES.contains(name)) {
            final var length = derivedType.unsigned("length");
            if (length != 128 && length != 192 && length != 256) {
                throw WebCryptoException.operation("AES keys are 128, 192 or 256 bits, not " + length);
            }
            return length;
        }
        if (AlgorithmParams.HMAC.equals(name)) {
            final var length = derivedType.optionalUnsigned("length");
            if (length != null && length == 0) {
                throw new TypeErrorException("HMAC length must not be zero");
            }
            return length != null ? length : (long) AlgorithmParams.blockBits(derivedType.hash());
        }
        return null;
    }

    private JsValue wrapKey(List<JsValue> args) {
        final var format = format(arg(args, 0));
        final var state = key(arg(args, 1));
        final var wrapping = key(arg(args, 2));
        final var algorithm = AlgorithmParams.normalize(arg(args, 3), "wrapKey", ops);
        wrapping.requireUsage("wrapKey", algorithm.name());
        final var exported = "jwk".equals(format)
                ? JwkJson.write(KeyExport.jwk(state)).getBytes(StandardCharsets.UTF_8)
                : KeyExport.bytes(format, state);
        return web.arrayBuffer(CryptoOperations.cipher(true, algorithm, wrapping, exported, ops));
    }

    private JsValue unwrapKey(List<JsValue> args) {
        final var format = format(arg(args, 0));
        final var wrapped = buffer(arg(args, 1));
        final var unwrapping = key(arg(args, 2));
        final var algorithm = AlgorithmParams.normalize(arg(args, 3), "unwrapKey", ops);
        final var keyAlgorithm = AlgorithmParams.normalize(arg(args, 4), "importKey", ops);
        final var extractable = JsCoercion.toBoolean(arg(args, 5));
        final var usages = usages(arg(args, 6));
        unwrapping.requireUsage("unwrapKey", algorithm.name());
        final var bytes = CryptoOperations.cipher(false, algorithm, unwrapping, wrapped, ops);
        final JsValue keyData;
        if ("jwk".equals(format)) {
            try {
                keyData = web.jsonParse(new String(bytes, StandardCharsets.UTF_8));
            } catch (JsThrowException malformed) {
                throw WebCryptoException.data("The unwrapped key is not a JSON JWK");
            }
        } else {
            keyData = new JsArrayBuffer(bytes);
        }
        return wrap(KeyImport.importKey(format, keyData, keyAlgorithm, extractable, usages, ops));
    }

    private JsObject plain() {
        final var object = new JsObject();
        object.setProto(intrinsics.proto(Proto.OBJECT));
        return object;
    }

    private JsObject jwkObject(Map<String, JsValue> members) {
        final var object = plain();
        members.forEach(object::defineValue);
        return object;
    }

    private JsValue algorithmObject(CryptoKeyState state) {
        if (state.getAlgorithmObject() == null) {
            final var algorithm = state.getAlgorithm();
            final var object = plain();
            object.defineValue("name", new JsString(algorithm.name()));
            if (algorithm.modulusLength() != null) {
                object.defineValue("modulusLength", new JsNumber(algorithm.modulusLength()));
                final var exponent = algorithm.publicExponent().toByteArray();
                final var start = exponent.length > 1 && exponent[0] == 0 ? 1 : 0;
                object.defineValue("publicExponent",
                        web.uint8(java.util.Arrays.copyOfRange(exponent, start, exponent.length)));
            }
            if (algorithm.hash() != null) {
                final var hash = plain();
                hash.defineValue("name", new JsString(algorithm.hash()));
                object.defineValue("hash", hash);
            }
            if (algorithm.length() != null) {
                object.defineValue("length", new JsNumber(algorithm.length()));
            }
            if (algorithm.namedCurve() != null) {
                object.defineValue("namedCurve", new JsString(algorithm.namedCurve()));
            }
            state.setAlgorithmObject(object);
        }
        return state.getAlgorithmObject();
    }

    private JsValue usagesObject(CryptoKeyState state) {
        if (state.getUsagesObject() == null) {
            final var items = new ArrayList<JsValue>();
            state.getUsages().forEach(usage -> items.add(new JsString(usage)));
            state.setUsagesObject(new JsArray(items));
        }
        return state.getUsagesObject();
    }
}
