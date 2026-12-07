export default (natives) => {
    const { Buffer } = natives;
    const webcrypto = globalThis.crypto;
    const MAX_RANDOM_CHUNK = 65536;
    const MAX_RANDOM_INT_RANGE = 2 ** 48 - 1;

    function codedError(Kind, code, message) {
        const error = new Kind(message);
        error.code = code;
        return error;
    }

    function toBuffer(data, encoding, name = "data") {
        if (typeof data === "string") {
            return Buffer.from(data, encoding === undefined || encoding === "buffer" ? "utf8" : encoding);
        }
        if (ArrayBuffer.isView(data)) {
            return data;
        }
        if (data instanceof ArrayBuffer) {
            return new Uint8Array(data);
        }
        throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", `The "${name}" argument must be of type string or an`
            + " instance of Buffer, TypedArray, or DataView.");
    }

    function updateBuffer(data, encoding) {
        return toBuffer(data, typeof encoding === "string" && Buffer.isEncoding(encoding) ? encoding : undefined);
    }

    function asBuffer(view) {
        return Buffer.from(view.buffer, view.byteOffset, view.byteLength);
    }

    function encode(buffer, encoding) {
        return typeof encoding === "string" && Buffer.isEncoding(encoding) ? asBuffer(buffer).toString(encoding)
            : buffer;
    }

    function requireString(value, name) {
        if (typeof value !== "string") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", `The "${name}" argument must be of type string.`);
        }
        return value;
    }

    function requireBinary(value, name) {
        if (!ArrayBuffer.isView(value) && !(value instanceof ArrayBuffer)) {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
                `The "${name}" argument must be an instance of ArrayBuffer, Buffer, TypedArray, or DataView.`);
        }
        return value;
    }

    function afterCallback(callback, run) {
        if (typeof callback !== "function") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "callback" argument must be of type function.');
        }
        return later(callback, run);
    }

    function concat(views) {
        return Buffer.concat(views);
    }

    function later(callback, run, spread = false) {
        if (callback === undefined) {
            return run();
        }
        if (typeof callback !== "function") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "callback" argument must be of type function.');
        }
        const result = run();
        setTimeout(() => spread ? callback(null, result.publicKey, result.privateKey) : callback(null, result), 0);
        return undefined;
    }

    const { secretBytes, ...keys } = createCryptoKeys(natives, { toBuffer, updateBuffer, concat, encode, codedError, later });

    class Hash {
        #handle;
        #done = false;

        constructor(handle) {
            this.#handle = handle;
        }

        #open() {
            if (this.#done) {
                throw codedError(Error, "ERR_CRYPTO_HASH_FINALIZED", "Digest already called");
            }
        }

        update(data, encoding) {
            this.#open();
            natives.digestUpdate(this.#handle, updateBuffer(data, encoding));
            return this;
        }

        digest(encoding) {
            this.#open();
            this.#done = true;
            return encode(natives.digestFinal(this.#handle), encoding);
        }

        copy() {
            this.#open();
            return new Hash(natives.digestCopy(this.#handle));
        }
    }

    class StreamEncoder {
        #encoding;
        #decoder;
        #pending = new Uint8Array(0);

        constructor(encoding) {
            this.#encoding = encoding === "utf-8" ? "utf8" : encoding;
            this.#decoder = this.#encoding === "utf8" ? new TextDecoder() : null;
        }

        write(bytes, final) {
            if (!this.#encoding || this.#encoding === "buffer") {
                return bytes;
            }
            if (this.#decoder !== null) {
                return this.#decoder.decode(bytes, { stream: !final });
            }
            if (this.#encoding !== "base64" && this.#encoding !== "base64url") {
                return asBuffer(bytes).toString(this.#encoding);
            }
            const all = Buffer.concat([this.#pending, bytes]);
            const whole = final ? all.length : all.length - all.length % 3;
            this.#pending = all.subarray(whole);
            return all.subarray(0, whole).toString(this.#encoding);
        }
    }

    class Cipheriv {
        #handle;
        #encoder;
        #done = false;

        constructor(algorithm, key, iv, options, decipher) {
            this.#handle = natives.cipher(String(algorithm), secretBytes(key),
                iv === null ? null : toBuffer(iv, undefined, "iv"), decipher, options?.authTagLength ?? NaN);
        }

        #output(bytes, encoding, final) {
            this.#encoder ??= new StreamEncoder(encoding);
            return this.#encoder.write(bytes, final);
        }

        update(data, inputEncoding, outputEncoding) {
            if (this.#done) {
                throw new Error("Trying to add data in unsupported state");
            }
            return this.#output(natives.cipherUpdate(this.#handle, updateBuffer(data, inputEncoding)), outputEncoding,
                false);
        }

        final(outputEncoding) {
            if (this.#done) {
                throw codedError(Error, "ERR_CRYPTO_INVALID_STATE", "Invalid state");
            }
            this.#done = true;
            return this.#output(natives.cipherFinal(this.#handle), outputEncoding, true);
        }

        setAAD(buffer) {
            natives.cipherAad(this.#handle, toBuffer(buffer, undefined, "buffer"));
            return this;
        }

        setAuthTag(tag, encoding) {
            natives.cipherSetTag(this.#handle, toBuffer(tag, encoding, "buffer"));
            return this;
        }

        getAuthTag() {
            return natives.cipherTag(this.#handle);
        }

        setAutoPadding(autoPadding = true) {
            natives.cipherPadding(this.#handle, autoPadding);
            return this;
        }
    }

    function fillRandom(view) {
        const bytes = new Uint8Array(view.buffer, view.byteOffset, view.byteLength);
        for (let offset = 0; offset < bytes.length; offset += MAX_RANDOM_CHUNK) {
            webcrypto.getRandomValues(bytes.subarray(offset, offset + MAX_RANDOM_CHUNK));
        }
        return view;
    }

    function checkSize(value, name, max) {
        if (typeof value !== "number") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", `The "${name}" argument must be of type number.`);
        }
        if (!Number.isInteger(value) || value < 0 || value > max) {
            throw codedError(RangeError, "ERR_OUT_OF_RANGE",
                `The value of "${name}" is out of range. It must be >= 0 && <= ${max}. Received ${value}`);
        }
        return value;
    }

    function randomBytes(size, callback) {
        const buffer = Buffer.alloc(checkSize(size, "size", 2 ** 31 - 1));
        return later(callback, () => fillRandom(buffer));
    }

    function randomFillSync(buffer, offset = 0, size) {
        if (!ArrayBuffer.isView(buffer) && !(buffer instanceof ArrayBuffer)) {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE",
                'The "buf" argument must be an instance of ArrayBuffer or ArrayBufferView.');
        }
        const view = buffer instanceof ArrayBuffer ? new Uint8Array(buffer) : new Uint8Array(buffer.buffer,
            buffer.byteOffset, buffer.byteLength);
        checkSize(offset, "offset", view.length);
        const length = size === undefined ? view.length - offset : checkSize(size, "size", view.length - offset);
        fillRandom(view.subarray(offset, offset + length));
        return buffer;
    }

    function randomInt(min, max, callback) {
        if (typeof max === "function" || max === undefined) {
            [min, max, callback] = [0, min, max];
        }
        for (const [name, value] of [["min", min], ["max", max]]) {
            if (!Number.isSafeInteger(value)) {
                throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", `The "${name}" argument must be a safe integer.`);
            }
        }
        if (max <= min) {
            throw codedError(RangeError, "ERR_OUT_OF_RANGE",
                `The value of "max" is out of range. It must be greater than the value of "min" (${min}).`);
        }
        const range = max - min;
        if (range > MAX_RANDOM_INT_RANGE) {
            throw codedError(RangeError, "ERR_OUT_OF_RANGE",
                `The value of "max - min" is out of range. It must be <= ${MAX_RANDOM_INT_RANGE}.`);
        }
        const limit = 2 ** 48 - 2 ** 48 % range;
        const bytes = new Uint8Array(6);
        let value;
        do {
            webcrypto.getRandomValues(bytes);
            value = bytes.reduce((total, byte) => total * 256 + byte, 0);
        } while (value >= limit);
        return later(callback, () => min + value % range);
    }

    function timingSafeEqual(a, b) {
        const left = toBuffer(requireBinary(a, "buf1"), undefined, "buf1");
        const right = toBuffer(requireBinary(b, "buf2"), undefined, "buf2");
        if (left.byteLength !== right.byteLength) {
            throw codedError(RangeError, "ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH",
                "Input buffers must have the same byte length");
        }
        return webcrypto.timingSafeEqual(left, right);
    }

    function pbkdf2Sync(password, salt, iterations, keylen, digest) {
        if (typeof digest !== "string") {
            throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "digest" argument must be of type string.');
        }
        return natives.pbkdf2(digest, toBuffer(password, undefined, "password"), toBuffer(salt, undefined, "salt"),
            iterations, keylen);
    }

    function scryptSync(password, salt, keylen, options = undefined) {
        const { N, cost, r, blockSize, p, parallelization, maxmem = 32 * 1024 * 1024 } = options ?? {};
        return natives.scrypt(toBuffer(password, undefined, "password"), toBuffer(salt, undefined, "salt"), keylen,
            N || cost || 16384, r || blockSize || 8, p || parallelization || 1, maxmem);
    }

    function hkdfSync(digest, ikm, salt, info, keylen) {
        const out = natives.hkdf(String(digest), secretBytes(ikm), toBuffer(salt, undefined, "salt"),
            toBuffer(info, undefined, "info"), keylen);
        return out.buffer.slice(out.byteOffset, out.byteOffset + out.byteLength);
    }

    return {
        ...keys,
        createHash: (algorithm) => new Hash(natives.hash(requireString(algorithm, "algorithm"))),
        createHmac: (algorithm, key) => new Hash(natives.hmac(requireString(algorithm, "hmac"), secretBytes(key))),
        createSign: (algorithm) => keys.createSign(requireString(algorithm, "algorithm")),
        createVerify: (algorithm) => keys.createVerify(requireString(algorithm, "algorithm")),
        hash: (algorithm, data, outputEncoding = "hex") => encode(new Hash(natives.hash(requireString(algorithm,
            "algorithm"))).update(data).digest(), outputEncoding),
        getHashes: () => natives.hashes(),
        getCiphers: () => natives.ciphers(),
        getCurves: () => ["prime256v1", "secp384r1", "secp521r1"],
        createCipheriv: (algorithm, key, iv, options) => new Cipheriv(algorithm, key, iv, options, false),
        createDecipheriv: (algorithm, key, iv, options) => new Cipheriv(algorithm, key, iv, options, true),
        randomBytes,
        pseudoRandomBytes: randomBytes,
        randomFillSync,
        randomFill: (buffer, ...rest) => {
            const callback = rest.pop();
            return afterCallback(callback, () => randomFillSync(buffer, ...rest));
        },
        randomInt,
        randomUUID: (options) => {
            if (options !== undefined && (options === null || typeof options !== "object" || Array.isArray(options))) {
                throw codedError(TypeError, "ERR_INVALID_ARG_TYPE", 'The "options" argument must be of type object.');
            }
            return webcrypto.randomUUID();
        },
        getRandomValues: (array) => webcrypto.getRandomValues(array),
        timingSafeEqual,
        pbkdf2Sync,
        pbkdf2: (password, salt, iterations, keylen, digest, callback) => afterCallback(callback,
            () => pbkdf2Sync(password, salt, iterations, keylen, digest)),
        scryptSync,
        scrypt: (password, salt, keylen, options, callback) => typeof options === "function"
            ? later(options, () => scryptSync(password, salt, keylen))
            : afterCallback(callback, () => scryptSync(password, salt, keylen, options)),
        hkdfSync,
        hkdf: (digest, ikm, salt, info, keylen, callback) => afterCallback(callback,
            () => hkdfSync(digest, ikm, salt, info, keylen)),
        webcrypto,
        subtle: webcrypto.subtle,
    };
};
