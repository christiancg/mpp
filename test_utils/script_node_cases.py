import base64
import hashlib
import hmac
import os
import subprocess

import base_utils as bu
import script_crypto_cases as crypto_cases
from base_utils import check, check_result, section

DATA = crypto_cases.DATA

MODULES = """import EventEmitter, { once } from "node:events";
import { format, inspect, promisify, types } from "util";
import { parse, stringify } from "querystring";
import url from "url";
const emitter = new EventEmitter();
setTimeout(() => emitter.emit("ready", "go"), 0);
const [value] = await once(emitter, "ready");
const later = promisify((n, done) => setTimeout(() => done(null, n * 2), 0));
return [value, await later(21), format("%s=%d %j", "a", 1, { b: [2] }), inspect({ a: [1, { b: new Map([[1, 2]]) }] }),
    types.isPromise(later(1)), { ...parse("a=1&a=2&b=x+y") }, stringify({ q: "ä b" }),
    url.parse("https://u@Example.com:81/p?x=1#h").host, url.resolve("https://a.com/b/c", "../d")];"""

SIGN_PKCS1 = """import crypto from "node:crypto";
import args from "args";
return crypto.createSign("RSA-SHA256").update(args.data).sign(args.key, "base64");"""

VERIFY_ECDSA = """import { verify } from "crypto";
import args from "args";
return verify("sha256", Buffer.from(args.data), args.key, Buffer.from(args.signature, "base64"));"""

DECRYPT_CBC = """import { createDecipheriv } from "crypto";
import args from "args";
const decipher = createDecipheriv("aes-256-cbc", Buffer.from(args.key, "hex"), Buffer.from(args.iv, "hex"));
return decipher.update(args.ciphertext, "base64", "utf8") + decipher.final("utf8");"""

PASSWORD_HASH = """import { scryptSync, randomBytes, timingSafeEqual, createHash, createHmac } from "crypto";
const salt = randomBytes(16);
const cost = { N: 2048 };
const stored = scryptSync("hunter2", salt, 32, cost);
const check = (attempt) => timingSafeEqual(stored, scryptSync(attempt, salt, 32, cost));
return [check("hunter2"), check("hunter3"), createHash("sha256").update("abc").digest("hex"),
    createHmac("sha256", "key").update("abc").digest("base64url"),
    scryptSync("password", "NaCl", 16, { N: 1024, r: 8, p: 16 }).toString("hex")];"""

ERRORS = """import crypto from "crypto";
const codes = [];
for (const attempt of [() => crypto.createHash("nope"), () => crypto.createCipheriv("aes-256-gcm", Buffer.alloc(3),
    Buffer.alloc(12)), () => crypto.scryptSync("a", "b", 8, { N: 3 }), () => crypto.timingSafeEqual(Buffer.alloc(1),
    Buffer.alloc(2))]) {
    try { attempt(); codes.push("none"); } catch (error) { codes.push(error.code ?? error.message); }
}
return codes;"""


def test_node_modules(conn: bu.Conn, project: str, work_dir: str):
    section("node:events, util, querystring and url answer like Node")
    check_result("the bundled Node modules import and behave like Node through RUN_SCRIPT",
                 crypto_cases.run(conn, project, MODULES),
                 ["go", 42, 'a=1 {"b":[2]}', "{ a: [ 1, { b: [Map] } ] }", True, {"a": ["1", "2"], "b": "x y"},
                  "q=%C3%A4%20b", "example.com:81", "https://a.com/d"])

    section("node:crypto interoperates with openssl")
    rsa = os.path.join(work_dir, "node-rsa.pem")
    crypto_cases.openssl("genrsa", "-traditional", "-out", rsa, "2048")
    signed = crypto_cases.run(conn, project, SIGN_PKCS1, {"key": crypto_cases.read(rsa), "data": DATA})
    data_path = os.path.join(work_dir, "node-data.txt")
    signature_path = os.path.join(work_dir, "node-rsa.sig")
    public_path = os.path.join(work_dir, "node-rsa-pub.pem")
    with open(data_path, "wb") as out:
        out.write(DATA.encode())
    with open(signature_path, "wb") as out:
        out.write(base64.b64decode(signed.get("result") or ""))
    crypto_cases.openssl("rsa", "-in", rsa, "-pubout", "-out", public_path)
    verified = subprocess.run(["openssl", "dgst", "-sha256", "-verify", public_path, "-signature", signature_path,
                               data_path], capture_output=True, text=True)
    check("a createSign signature over a PKCS#1 key verifies with openssl dgst",
          "Verified OK" in verified.stdout, f"script {signed} openssl {verified.stdout!r}")

    ec = os.path.join(work_dir, "node-ec.pem")
    crypto_cases.openssl("ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", ec)
    der_signature = crypto_cases.openssl("dgst", "-sha256", "-sign", ec, data_path)
    check_result("an openssl ECDSA signature verifies through crypto.verify with a SEC1 key",
                 crypto_cases.run(conn, project, VERIFY_ECDSA, {"key": crypto_cases.read(ec), "data": DATA,
                                                                "signature": base64.b64encode(der_signature).decode()}),
                 True)

    key = os.urandom(32).hex()
    iv = os.urandom(16).hex()
    encrypted = subprocess.run(["openssl", "enc", "-aes-256-cbc", "-K", key, "-iv", iv], input=DATA.encode(),
                               capture_output=True, check=True).stdout
    check_result("openssl enc -aes-256-cbc output decrypts through createDecipheriv",
                 crypto_cases.run(conn, project, DECRYPT_CBC, {"key": key, "iv": iv,
                                                               "ciphertext": base64.b64encode(encrypted).decode()}),
                 DATA)

    reference = hashlib.scrypt(b"password", salt=b"NaCl", n=1024, r=8, p=16, dklen=16).hex()
    hmac_reference = base64.urlsafe_b64encode(hmac.new(b"key", b"abc", hashlib.sha256).digest()).decode().rstrip("=")
    check_result("scrypt password hashing (N 2048 fits the suite's 4 MiB budget), hashes and HMACs agree with hashlib",
                 crypto_cases.run(conn, project, PASSWORD_HASH),
                 [True, False, hashlib.sha256(b"abc").hexdigest(), hmac_reference, reference])
    check_result("node:crypto failures carry Node's error codes",
                 crypto_cases.run(conn, project, ERRORS),
                 ["Digest method not supported", "ERR_CRYPTO_INVALID_KEYLEN", "ERR_CRYPTO_INVALID_SCRYPT_PARAMS",
                  "ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH"])
