function createCryptoKeys(natives, { toBuffer, updateBuffer, concat, encode, codedError, later }) {
    const TOKEN = Symbol("KeyObject");
    const constants = {
        RSA_PKCS1_PADDING: 1, RSA_NO_PADDING: 3, RSA_PKCS1_OAEP_PADDING: 4, RSA_PKCS1_PSS_PADDING: 6,
        RSA_PSS_SALTLEN_DIGEST: -1, RSA_PSS_SALTLEN_MAX_SIGN: -2, RSA_PSS_SALTLEN_AUTO: -2,
    };

    // noinspection JSCheckFunctionSignatures
    let handleOf;
    class NodeKeyObject {
        #handle;
        #info;

        constructor(token, handle) {
            if (token !== TOKEN) {
                throw codedError(TypeError, "ERR_ILLEGAL_CONSTRUCTOR", "Illegal constructor");
            }
            this.#handle = handle;
            this.#info = natives.keyInfo(handle);
        }

        static from(key) {
            if (Object.prototype.toString.call(key) !== "[object CryptoKey]") {
                throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
                    'The "key" argument must be an instance of CryptoKey.');
            }
            return new NodeKeyObject(TOKEN, natives.keyCryptoKey(key));
        }

        get type() {
            return this.#info.type;
        }

        get asymmetricKeyType() {
            return this.#info.asymmetricKeyType;
        }

        get asymmetricKeyDetails() {
            return this.#info.asymmetricKeyDetails === undefined ? undefined : { ...this.#info.asymmetricKeyDetails };
        }

        get symmetricKeySize() {
            return this.#info.symmetricKeySize;
        }

        export(options = undefined) {
            if (options !== undefined && (options === null || typeof options !== "object" || Array.isArray(options))) {
                throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "options" argument must be of type object.');
            }
            const { format, type = "", cipher, passphrase } = options ?? {};
            if (this.type === "secret") {
                if (format !== undefined && format !== "buffer" && format !== "jwk") {
                    throw codedError(TypeError, "ERR_INVALID_ARG_VALUE",
                        `The property 'options.format' must be one of: 'buffer', 'jwk'. Received '${format}'`);
                }
                return natives.keyExport(this.#handle, format === "jwk" ? "jwk" : "buffer", "");
            }
            if (format === "jwk") {
                return natives.keyExport(this.#handle, "jwk", "");
            }
            if (cipher !== undefined || passphrase !== undefined) {
                throw codedError(Error, "ERR_FEATURE_UNAVAILABLE_ON_PLATFORM",
                    "Encrypted private key export is not supported");
            }
            return natives.keyExport(this.#handle, format ?? "pem", type);
        }

        equals(other) {
            if (other === null || typeof other !== "object" || !(#handle in other)) {
                throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
                    'The "otherKeyObject" argument must be an instance of KeyObject.');
            }
            return natives.keyEquals(this.#handle, other.#handle);
        }

        get [Symbol.toStringTag]() {
            return "KeyObject";
        }

        static {
            handleOf = (key) => key.#handle;
        }
    }

    const KeyObject = NodeKeyObject;
    Object.defineProperty(KeyObject, "name", { value: "KeyObject" });
    const wrap = (handle) => new KeyObject(TOKEN, handle);
    const isCryptoKey = (value) => Object.prototype.toString.call(value) === "[object CryptoKey]";
    const isKeyInput = (value) => typeof value === "string" || ArrayBuffer.isView(value) || value instanceof ArrayBuffer;

    function handleFor(kind, input) {
        if (input instanceof KeyObject) {
            return fromKeyObject(kind, input);
        }
        if (isCryptoKey(input)) {
            return fromKeyObject(kind, KeyObject.from(input));
        }
        if (input === null || (typeof input !== "object" && typeof input !== "string")) {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
                'The "key" argument must be of type string or an instance of Buffer, KeyObject or an object.');
        }
        const { key, format = "pem", type, encoding, passphrase } = isKeyInput(input) ? { key: input } : input;
        if (key instanceof KeyObject || isCryptoKey(key)) {
            return handleFor(kind, key);
        }
        if (passphrase !== undefined) {
            throw codedError(Error, "ERR_FEATURE_UNAVAILABLE_ON_PLATFORM", "Encrypted private keys are not supported");
        }
        switch (format) {
            case "jwk":
                return natives.keyJwk(kind, key);
            case "pem":
                return natives.keyPem(kind, typeof key === "string" ? key
                    : encode(toBuffer(key, encoding, "key"), "utf8"));
            case "der":
                return natives.keyDer(kind, toBuffer(key, encoding, "key"), type ?? "");
            default:
                throw codedError(TypeError, "ERR_INVALID_ARG_VALUE",
                    `The property 'key.format' must be one of: 'pem', 'der', 'jwk'. Received '${format}'`);
        }
    }

    function fromKeyObject(kind, key) {
        if (key.type === kind) {
            return handleOf(key);
        }
        if (kind === "public" && key.type === "private") {
            return natives.keyDerive(handleOf(key));
        }
        throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
            `The "key" argument must be a ${kind} KeyObject or key material. Received a ${key.type} KeyObject`);
    }

    function signingHandle(kind, input) {
        if (kind === "public" && !(input instanceof KeyObject) && !isCryptoKey(input)) {
            const text = typeof input === "string" ? input : typeof input?.key === "string" ? input.key : "";
            if (text.includes("PRIVATE KEY")) {
                return handleFor("private", input);
            }
        }
        return input instanceof KeyObject && input.type === "private" ? handleOf(input)
            : handleFor(kind, input);
    }

    function optionsOf(key) {
        return key !== null && typeof key === "object" && !(key instanceof KeyObject) && !isCryptoKey(key)
            && !ArrayBuffer.isView(key) ? key : {};
    }

    function signOptions(key) {
        const { dsaEncoding = "der", padding = constants.RSA_PKCS1_PADDING,
            saltLength = constants.RSA_PSS_SALTLEN_MAX_SIGN } = optionsOf(key);
        return [dsaEncoding, padding, saltLength];
    }

    function sign(algorithm, data, key, callback) {
        const digest = algorithm ?? null;
        const run = () => natives.sign(signingHandle("private", key), toBuffer(data), digest, ...signOptions(key));
        return later(callback, run);
    }

    function verify(algorithm, data, key, signature, callback) {
        const digest = algorithm ?? null;
        const run = () => natives.verify(signingHandle("public", key), toBuffer(data), digest, ...signOptions(key),
            toBuffer(signature, undefined, "signature"));
        return later(callback, run);
    }

    class Sign {
        #algorithm;
        #chunks = [];

        constructor(algorithm) {
            this.#algorithm = algorithm;
        }

        update(data, encoding) {
            this.#chunks.push(concat([updateBuffer(data, encoding)]));
            return this;
        }

        sign(key, outputEncoding) {
            return encode(sign(this.#algorithm, concat(this.#chunks), key), outputEncoding);
        }
    }

    class Verify {
        #algorithm;
        #chunks = [];

        constructor(algorithm) {
            this.#algorithm = algorithm;
        }

        update(data, encoding) {
            this.#chunks.push(concat([updateBuffer(data, encoding)]));
            return this;
        }

        verify(key, signature, signatureEncoding) {
            return verify(this.#algorithm, concat(this.#chunks), key,
                toBuffer(signature, signatureEncoding ?? "utf8", "signature"));
        }
    }

    function rsa(encrypt, kind) {
        return (key, buffer) => {
            const { padding = constants.RSA_PKCS1_OAEP_PADDING, oaepHash = "sha1", oaepLabel } = optionsOf(key);
            const label = oaepLabel === undefined ? new Uint8Array(0) : toBuffer(oaepLabel);
            return natives.rsaCrypt(encrypt, handleFor(kind, key), toBuffer(buffer, undefined, "buffer"), padding,
                oaepHash, label);
        };
    }

    function generateKeyPairSync(type, options = undefined) {
        const { modulusLength = 0, publicExponent = 65537, namedCurve, publicKeyEncoding, privateKeyEncoding } =
            options ?? {};
        const [publicHandle, privateHandle] = natives.keyGenerate(String(type), modulusLength, Number(publicExponent),
            namedCurve);
        const publicKey = wrap(publicHandle);
        const privateKey = wrap(privateHandle);
        return {
            publicKey: publicKeyEncoding ? publicKey.export(publicKeyEncoding) : publicKey,
            privateKey: privateKeyEncoding ? privateKey.export(privateKeyEncoding) : privateKey,
        };
    }

    function generateKeySync(type, options = undefined) {
        const { length } = options ?? {};
        const valid = type === "hmac" ? Number.isInteger(length) && length >= 8 && length <= 2 ** 31 - 1
            : type === "aes" && [128, 192, 256].includes(length);
        if (!valid) {
            throw codedError(TypeError, "ERR_INVALID_ARG_VALUE",
                `The property 'options.length' is invalid for a ${type} key. Received ${length}`);
        }
        const bytes = new Uint8Array(Math.floor(length / 8));
        globalThis.crypto.getRandomValues(bytes);
        return wrap(natives.keySecret(bytes));
    }

    return {
        KeyObject,
        constants,
        createPublicKey: (key) => wrap(handleFor("public", key)),
        createPrivateKey: (key) => wrap(handleFor("private", key)),
        createSecretKey: (key, encoding) => wrap(natives.keySecret(key instanceof KeyObject ? key.export()
            : toBuffer(key, encoding, "key"))),
        secretBytes: (key) => key instanceof KeyObject ? key.export() : toBuffer(key, undefined, "key"),
        sign,
        verify,
        createSign: (algorithm) => new Sign(algorithm),
        createVerify: (algorithm) => new Verify(algorithm),
        publicEncrypt: rsa(true, "public"),
        privateDecrypt: rsa(false, "private"),
        generateKeyPairSync,
        generateKeyPair: (type, options, callback) => later(callback, () => generateKeyPairSync(type, options), true),
        generateKeySync,
        generateKey: (type, options, callback) => later(callback, () => generateKeySync(type, options)),
        diffieHellman: ({ privateKey, publicKey }) => natives.agree(handleFor("private", privateKey),
            handleFor("public", publicKey)),
    };
}
