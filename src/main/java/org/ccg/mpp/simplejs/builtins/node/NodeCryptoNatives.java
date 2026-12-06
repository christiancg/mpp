package org.ccg.mpp.simplejs.builtins.node;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javax.crypto.Mac;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.builtins.node.NodeKeyReader.NodeKey;
import org.ccg.mpp.simplejs.builtins.node.NodeSignatures.Options;
import org.ccg.mpp.simplejs.builtins.subtle.KeyMaterial;
import org.ccg.mpp.simplejs.builtins.subtle.WebCryptoException;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NodeCryptoNatives {
    private static final int OPTIONS_START = 2;
    private final InterpreterOps ops;
    private final Intrinsics intrinsics;

    private NodeCryptoNatives(InterpreterOps ops, Intrinsics intrinsics) {
        this.ops = ops;
        this.intrinsics = intrinsics;
    }

    static void install(JsObject natives, InterpreterOps ops, Intrinsics intrinsics) {
        final var crypto = new NodeCryptoNatives(ops, intrinsics);
        crypto.installDigests(natives);
        crypto.installCiphers(natives);
        crypto.installKeys(natives);
    }

    private void installDigests(JsObject natives) {
        bind(natives, "hash", args -> handle(NodeDigests.digest(text(args, 0), intrinsics)));
        bind(natives, "hmac", args -> handle(NodeDigests.mac(text(args, 0), bytes(args, 1), intrinsics)));
        bind(natives, "digestUpdate", args -> {
            final var data = bytes(args, 1);
            InterpreterOps.paceWork(ops, data.length);
            switch (slot(args, 0)) {
                case MessageDigest digest -> digest.update(data);
                case Mac mac -> mac.update(data);
                default -> throw stale();
            }
            return JsUndefined.getInstance();
        });
        bind(natives, "digestFinal", args -> buffer(switch (slot(args, 0)) {
            case MessageDigest digest -> digest.digest();
            case Mac mac -> mac.doFinal();
            default -> throw stale();
        }));
        bind(natives, "digestCopy", args -> {
            try {
                return handle(switch (slot(args, 0)) {
                    case MessageDigest digest -> digest.clone();
                    case Mac mac -> mac.clone();
                    default -> throw stale();
                });
            } catch (CloneNotSupportedException unsupported) {
                throw NodeErrors.withCode(intrinsics, "Error", "ERR_CRYPTO_HASH_FINALIZED", "Hash cannot be copied");
            }
        });
        bind(natives, "hashes", _ -> strings(NodeDigests.NAMES));
        bind(natives, "pbkdf2", args -> buffer(NodeKdfs.pbkdf2(text(args, 0), bytes(args, 1), bytes(args, 2),
                number(args, 3), number(args, 4), ops, intrinsics)));
        bind(natives, "hkdf", args -> buffer(NodeKdfs.hkdf(text(args, 0), bytes(args, 1), bytes(args, 2),
                bytes(args, 3), number(args, 4), ops, intrinsics)));
        bind(natives, "scrypt", args -> buffer(NodeKdfs.scrypt(bytes(args, 0), bytes(args, 1), number(args, 2),
                number(args, 3), number(args, 4), number(args, 5), number(args, 6), ops, intrinsics)));
    }

    private void installCiphers(JsObject natives) {
        bind(natives, "cipher",
                args -> handle(NodeCiphers.create(text(args, 0), bytes(args, 1),
                        arg(args, 2) instanceof JsNull ? null : bytes(args, 2), JsCoercion.toBoolean(arg(args, 3)),
                        number(args, 4), intrinsics)));
        bind(natives, "cipherPadding", args -> {
            NodeCiphers.setPadding(cipher(args), JsCoercion.toBoolean(arg(args, 1)));
            return JsUndefined.getInstance();
        });
        bind(natives, "cipherAad", args -> {
            NodeCiphers.setAad(cipher(args), bytes(args, 1), intrinsics);
            return JsUndefined.getInstance();
        });
        bind(natives, "cipherSetTag", args -> {
            NodeCiphers.setAuthTag(cipher(args), bytes(args, 1), intrinsics);
            return JsUndefined.getInstance();
        });
        bind(natives, "cipherTag", args -> buffer(NodeCiphers.authTag(cipher(args), intrinsics)));
        bind(natives, "cipherUpdate",
                args -> buffer(NodeCiphers.update(cipher(args), bytes(args, 1), ops, intrinsics)));
        bind(natives, "cipherFinal", args -> buffer(NodeCiphers.doFinal(cipher(args), intrinsics)));
        bind(natives, "ciphers", _ -> strings(NodeCiphers.NAMES));
    }

    private void installKeys(JsObject natives) {
        bind(natives, "keySecret", args -> handle(NodeKeyReader.secret(bytes(args, 0), intrinsics)));
        bind(natives, "keyPem", args -> handle(NodeKeyReader.pem(text(args, 0), text(args, 1), intrinsics)));
        bind(natives, "keyDer",
                args -> handle(NodeKeyReader.der(text(args, 0), bytes(args, 1), text(args, 2), intrinsics)));
        bind(natives, "keyJwk", args -> handle(NodeKeyReader.jwk(text(args, 0), arg(args, 1), ops)));
        bind(natives, "keyCryptoKey", args -> handle(fromCryptoKey(arg(args, 0))));
        bind(natives, "keyDerive", args -> handle(NodeKeyReader.derived(key(args, 0), intrinsics)));
        bind(natives, "keyInfo", args -> NodeKeys.info(key(args, 0), intrinsics));
        bind(natives, "keyExport",
                args -> NodeKeys.export(key(args, 0), text(args, 1), text(args, 2), ops, intrinsics));
        bind(natives, "keyEquals", args -> JsBoolean.of(NodeKeys.equal(key(args, 0), key(args, 1))));
        bind(natives, "keyGenerate", args -> {
            final var pair = NodeKeys.generate(text(args, 0), number(args, 1), number(args, 2),
                    arg(args, 3) instanceof JsUndefined ? null : text(args, 3), ops, intrinsics);
            return new JsArray(List.of(handle(pair[0]), handle(pair[1])));
        });
        bind(natives, "sign",
                args -> buffer(NodeSignatures.sign(key(args, 0), bytes(args, 1), options(args), ops, intrinsics)));
        bind(natives, "verify", args -> JsBoolean.of(
                NodeSignatures.verify(key(args, 0), bytes(args, 1), bytes(args, 6), options(args), ops, intrinsics)));
        bind(natives, "rsaCrypt", args -> buffer(NodeSignatures.rsaCrypt(JsCoercion.toBoolean(arg(args, 0)),
                key(args, 1), bytes(args, 2), (int) number(args, 3), text(args, 4), bytes(args, 5), ops, intrinsics)));
        bind(natives, "agree", args -> buffer(NodeSignatures.agree(key(args, 0), key(args, 1), ops, intrinsics)));
    }

    private NodeKey fromCryptoKey(JsValue value) {
        final var key = KeyMaterial.keyOf(value);
        if (key == null) {
            throw NodeErrors.invalidArgType(intrinsics, "key", "an instance of CryptoKey", value);
        }
        return switch (key) {
            case java.security.PrivateKey _ -> new NodeKey(NodeKeyReader.PRIVATE, key);
            case java.security.PublicKey _ -> new NodeKey(NodeKeyReader.PUBLIC, key);
            default -> new NodeKey(NodeKeyReader.SECRET, key);
        };
    }

    private Options options(List<JsValue> args) {
        final var digest = arg(args, OPTIONS_START);
        final var encoding = arg(args, OPTIONS_START + 1);
        return new Options(digest instanceof JsUndefined || digest instanceof JsNull ? null : text(args, OPTIONS_START),
                encoding instanceof JsUndefined ? "der" : text(args, OPTIONS_START + 1),
                (int) number(args, OPTIONS_START + 2), (int) number(args, OPTIONS_START + 3));
    }

    private void bind(JsObject natives, String name, Function<List<JsValue>, JsValue> body) {
        NodeNatives.function(natives, name, args -> {
            try {
                return body.apply(args);
            } catch (WebCryptoException rejected) {
                throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE", rejected.getMessage());
            }
        });
    }

    private JsObject handle(Object state) {
        final var handle = new JsObject();
        handle.setInternalSlot(state);
        return handle;
    }

    private Object slot(List<JsValue> args, int index) {
        if (arg(args, index) instanceof JsObject object && object.getInternalSlot() != null) {
            return object.getInternalSlot();
        }
        throw stale();
    }

    private NodeCiphers.Handle cipher(List<JsValue> args) {
        if (slot(args, 0) instanceof NodeCiphers.Handle handle) {
            return handle;
        }
        throw stale();
    }

    private NodeKey key(List<JsValue> args, int index) {
        if (slot(args, index) instanceof NodeKey key) {
            return key;
        }
        throw stale();
    }

    private RuntimeException stale() {
        return NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_THIS", "Value of \"this\" is not valid");
    }

    private String text(List<JsValue> args, int index) {
        return JsCoercion.toStr(arg(args, index), ops);
    }

    private double number(List<JsValue> args, int index) {
        return JsCoercion.toNumber(arg(args, index), ops);
    }

    private byte[] bytes(List<JsValue> args, int index) {
        final var bytes = WebApis.bufferSource(arg(args, index));
        if (bytes == null) {
            throw NodeErrors.invalidArgType(intrinsics, "data", "an instance of Buffer, TypedArray or DataView",
                    arg(args, index));
        }
        return bytes;
    }

    private JsValue buffer(byte[] bytes) {
        return BufferBuiltins.wrap(bytes, ops, intrinsics);
    }

    private JsValue strings(List<String> names) {
        final var items = new ArrayList<JsValue>();
        names.forEach(name -> items.add(new JsString(name)));
        return new JsArray(items);
    }
}
