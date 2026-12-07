/// <reference lib="dom" />

declare namespace mppCrypto {
    type BinaryLike = string | ArrayBufferView;
    type KeyType = "rsa" | "rsa-pss" | "ec" | "ed25519" | "x25519";
    type KeyFormat = "pem" | "der" | "jwk";
    type Callback<T> = (error: Error | null, value: T) => void;
    interface AsymmetricKeyDetails {
        modulusLength?: number;
        publicExponent?: bigint;
        hashAlgorithm?: string;
        mgf1HashAlgorithm?: string;
        saltLength?: number;
        namedCurve?: string;
    }
    interface KeyExportOptions {
        format?: "pem" | "der";
        type?: "spki" | "pkcs8";
    }
    class KeyObject {
        private constructor();
        static from(key: CryptoKey): KeyObject;
        readonly type: "secret" | "public" | "private";
        readonly asymmetricKeyType?: KeyType;
        readonly asymmetricKeyDetails?: AsymmetricKeyDetails;
        readonly symmetricKeySize?: number;
        export(options: { format: "jwk" }): JsonWebKey;
        export(options: KeyExportOptions & { format: "der" }): Buffer;
        export(options?: KeyExportOptions & { format?: "pem" }): string | Buffer;
        export(options?: { format?: "buffer" }): Buffer;
        equals(other: KeyObject): boolean;
    }
    interface SignOptions {
        dsaEncoding?: "der" | "ieee-p1363";
        padding?: number;
        saltLength?: number;
    }
    interface KeyInput extends SignOptions {
        key: string | ArrayBuffer | ArrayBufferView | KeyObject | CryptoKey;
        format?: "pem" | "der";
        type?: "spki" | "pkcs8" | "pkcs1" | "sec1";
        encoding?: BufferEncoding;
    }
    interface JwkInput extends SignOptions {
        key: JsonWebKey;
        format: "jwk";
    }
    type KeyLike = string | ArrayBuffer | ArrayBufferView | KeyObject | CryptoKey | KeyInput | JwkInput;
    interface RsaOptions {
        key: KeyLike;
        padding?: number;
        oaepHash?: string;
        oaepLabel?: BinaryLike;
    }
    interface Hash {
        update(data: BinaryLike | ArrayBuffer, inputEncoding?: BufferEncoding): this;
        digest(encoding?: "buffer"): Buffer;
        digest(encoding: BufferEncoding): string;
        copy(): Hash;
    }
    type Hmac = Omit<Hash, "copy">;
    interface Cipher {
        update(data: BinaryLike | ArrayBuffer, inputEncoding?: BufferEncoding): Buffer;
        update(
            data: BinaryLike | ArrayBuffer,
            inputEncoding: BufferEncoding | undefined,
            outputEncoding: BufferEncoding,
        ): string;
        final(): Buffer;
        final(outputEncoding: BufferEncoding): string;
        setAAD(buffer: ArrayBufferView): this;
        setAuthTag(tag: BinaryLike, encoding?: BufferEncoding): this;
        getAuthTag(): Buffer;
        setAutoPadding(autoPadding?: boolean): this;
    }
    interface Sign {
        update(data: BinaryLike, inputEncoding?: BufferEncoding): this;
        sign(key: KeyLike): Buffer;
        sign(key: KeyLike, outputEncoding: BufferEncoding): string;
    }
    interface Verify {
        update(data: BinaryLike, inputEncoding?: BufferEncoding): this;
        verify(key: KeyLike, signature: BinaryLike, signatureEncoding?: BufferEncoding): boolean;
    }
    interface ScryptOptions {
        N?: number;
        cost?: number;
        r?: number;
        blockSize?: number;
        p?: number;
        parallelization?: number;
        maxmem?: number;
    }
    interface KeyPairOptions {
        modulusLength?: number;
        publicExponent?: number | bigint;
        namedCurve?: string;
    }
    interface KeyPairEncodingOptions extends KeyPairOptions {
        publicKeyEncoding: KeyExportOptions | { format: "jwk" };
        privateKeyEncoding: KeyExportOptions | { format: "jwk" };
    }
    interface KeyPair<T> {
        publicKey: T;
        privateKey: T;
    }
    const constants: {
        readonly RSA_PKCS1_PADDING: 1;
        readonly RSA_NO_PADDING: 3;
        readonly RSA_PKCS1_OAEP_PADDING: 4;
        readonly RSA_PKCS1_PSS_PADDING: 6;
        readonly RSA_PSS_SALTLEN_DIGEST: -1;
        readonly RSA_PSS_SALTLEN_MAX_SIGN: -2;
        readonly RSA_PSS_SALTLEN_AUTO: -2;
    };
    const webcrypto: Crypto;
    const subtle: SubtleCrypto;

    function createHash(algorithm: string): Hash;
    function createHmac(algorithm: string, key: BinaryLike | KeyObject): Hmac;
    function hash(algorithm: string, data: BinaryLike, outputEncoding: "buffer"): Buffer;
    function hash(algorithm: string, data: BinaryLike, outputEncoding?: BufferEncoding): string;
    function getHashes(): string[];
    function getCiphers(): string[];
    function getCurves(): string[];
    function createCipheriv(
        algorithm: string,
        key: BinaryLike | KeyObject,
        iv: BinaryLike | null,
        options?: { authTagLength?: number },
    ): Cipher;
    function createDecipheriv(
        algorithm: string,
        key: BinaryLike | KeyObject,
        iv: BinaryLike | null,
        options?: { authTagLength?: number },
    ): Cipher;
    function randomBytes(size: number): Buffer;
    function randomBytes(size: number, callback: Callback<Buffer>): void;
    function pseudoRandomBytes(size: number): Buffer;
    function randomFillSync<T extends ArrayBuffer | ArrayBufferView>(buffer: T, offset?: number, size?: number): T;
    function randomFill<T extends ArrayBuffer | ArrayBufferView>(buffer: T, callback: Callback<T>): void;
    function randomFill<T extends ArrayBuffer | ArrayBufferView>(
        buffer: T,
        offset: number,
        callback: Callback<T>,
    ): void;
    function randomFill<T extends ArrayBuffer | ArrayBufferView>(
        buffer: T,
        offset: number,
        size: number,
        callback: Callback<T>,
    ): void;
    function randomInt(minOrMax: number, max?: number): number;
    function randomInt(max: number, callback: Callback<number>): void;
    function randomInt(min: number, max: number, callback: Callback<number>): void;
    function randomUUID(): `${string}-${string}-${string}-${string}-${string}`;
    function getRandomValues<T extends ArrayBufferView>(array: T): T;
    function timingSafeEqual(a: ArrayBuffer | ArrayBufferView, b: ArrayBuffer | ArrayBufferView): boolean;
    function pbkdf2Sync(
        password: BinaryLike,
        salt: BinaryLike,
        iterations: number,
        keylen: number,
        digest: string,
    ): Buffer;
    function pbkdf2(
        password: BinaryLike,
        salt: BinaryLike,
        iterations: number,
        keylen: number,
        digest: string,
        callback: Callback<Buffer>,
    ): void;
    function scryptSync(password: BinaryLike, salt: BinaryLike, keylen: number, options?: ScryptOptions): Buffer;
    function scrypt(password: BinaryLike, salt: BinaryLike, keylen: number, callback: Callback<Buffer>): void;
    function scrypt(
        password: BinaryLike,
        salt: BinaryLike,
        keylen: number,
        options: ScryptOptions,
        callback: Callback<Buffer>,
    ): void;
    function hkdfSync(
        digest: string,
        ikm: BinaryLike | KeyObject,
        salt: BinaryLike,
        info: BinaryLike,
        keylen: number,
    ): ArrayBuffer;
    function hkdf(
        digest: string,
        ikm: BinaryLike | KeyObject,
        salt: BinaryLike,
        info: BinaryLike,
        keylen: number,
        callback: Callback<ArrayBuffer>,
    ): void;
    function createPublicKey(key: KeyLike): KeyObject;
    function createPrivateKey(key: KeyLike): KeyObject;
    function createSecretKey(key: ArrayBufferView | KeyObject): KeyObject;
    function createSecretKey(key: string, encoding: BufferEncoding): KeyObject;
    function sign(algorithm: string | null | undefined, data: BinaryLike, key: KeyLike): Buffer;
    function sign(
        algorithm: string | null | undefined,
        data: BinaryLike,
        key: KeyLike,
        callback: Callback<Buffer>,
    ): void;
    function verify(
        algorithm: string | null | undefined,
        data: BinaryLike,
        key: KeyLike,
        signature: BinaryLike,
    ): boolean;
    function verify(
        algorithm: string | null | undefined,
        data: BinaryLike,
        key: KeyLike,
        signature: BinaryLike,
        callback: Callback<boolean>,
    ): void;
    function createSign(algorithm: string): Sign;
    function createVerify(algorithm: string): Verify;
    function publicEncrypt(key: KeyLike | RsaOptions, buffer: BinaryLike): Buffer;
    function privateDecrypt(key: KeyLike | RsaOptions, buffer: BinaryLike): Buffer;
    function diffieHellman(options: { privateKey: KeyLike; publicKey: KeyLike }): Buffer;
    function generateKeyPairSync(type: KeyType, options: KeyPairEncodingOptions): KeyPair<string | Buffer | JsonWebKey>;
    function generateKeyPairSync(type: KeyType, options?: KeyPairOptions): KeyPair<KeyObject>;
    function generateKeyPair(
        type: KeyType,
        options: KeyPairOptions | undefined,
        callback: (error: Error | null, publicKey: KeyObject, privateKey: KeyObject) => void,
    ): void;
    function generateKeySync(type: "hmac" | "aes", options: { length: number }): KeyObject;
    function generateKey(type: "hmac" | "aes", options: { length: number }, callback: Callback<KeyObject>): void;
}

declare module "crypto" {
    export = mppCrypto;
}

declare module "node:crypto" {
    export = mppCrypto;
}
