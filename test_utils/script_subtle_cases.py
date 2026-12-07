import base64
import os
import subprocess

import base_utils as bu
import script_crypto_cases as crypto_cases
from base_utils import check, check_result, section

DATA = crypto_cases.DATA

ED25519_SIGN = """import args from "args";
const pkcs8 = Uint8Array.from(atob(args.pkcs8), c => c.charCodeAt(0));
const key = await crypto.subtle.importKey("pkcs8", pkcs8, "Ed25519", false, ["sign"]);
const signature = new Uint8Array(await crypto.subtle.sign("Ed25519", key, new TextEncoder().encode(args.data)));
return btoa(String.fromCharCode(...signature));"""

ES256_VERIFY = """import args from "args";
const bytes = (text) => Uint8Array.from(atob(text), c => c.charCodeAt(0));
const key = await crypto.subtle.importKey("spki", bytes(args.spki), { name: "ECDSA", namedCurve: "P-256" }, false,
    ["verify"]);
return crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, bytes(args.signature),
    new TextEncoder().encode(args.data));"""

JWT_FLOW = """
const b64u = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\\+/g, "-")
    .replace(/\\//g, "_").replace(/=/g, "");
const fromB64u = (text) => Uint8Array.from(atob(text.replace(/-/g, "+").replace(/_/g, "/")), c => c.charCodeAt(0));
const issuer = await crypto.subtle.generateKey({ name: "RSASSA-PKCS1-v1_5", modulusLength: 2048,
    publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["sign", "verify"]);
const jwks = { keys: [{ ...(await crypto.subtle.exportKey("jwk", issuer.publicKey)), kid: "k1", use: "sig" }] };
const encode = (value) => b64u(new TextEncoder().encode(JSON.stringify(value)));
const input = encode({ alg: "RS256", kid: "k1" }) + "." + encode({ sub: "ada", exp: 4102444800 });
const token = input + "." + b64u(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", issuer.privateKey,
    new TextEncoder().encode(input)));
const [head, body, signature] = token.split(".");
const header = JSON.parse(new TextDecoder().decode(fromB64u(head)));
const jwk = jwks.keys.find((key) => key.kid === header.kid);
const key = await crypto.subtle.importKey("jwk", jwk, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false,
    ["verify"]);
const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, fromB64u(signature),
    new TextEncoder().encode(head + "." + body));
const legacy = crypto.verify("RS256", jwk, head + "." + body, signature, "base64url");
const forged = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, fromB64u(signature),
    new TextEncoder().encode(head + "." + encode({ sub: "eve" })));
return [valid, legacy, forged, JSON.parse(new TextDecoder().decode(fromB64u(body))).sub];
"""

ERRORS = """
const names = [];
for (const attempt of [
    () => crypto.subtle.digest("MD5", new Uint8Array(1)),
    () => crypto.subtle.importKey("raw", new Uint8Array(7), "AES-GCM", true, ["encrypt"]),
    () => crypto.subtle.generateKey({ name: "AES-GCM", length: 128 }, true, []),
    () => crypto.subtle.decrypt({ name: "AES-GCM", iv: new Uint8Array(12) }, "not a key", new Uint8Array(16))]) {
    try { await attempt(); names.push("none"); } catch (e) { names.push(e.name + (e instanceof DOMException)); }
}
return names;
"""


def test_web_crypto(conn: bu.Conn, project: str, work_dir: str):
    section("crypto.subtle interoperates with openssl and runs a JWT/JWKS flow")
    private_pem = os.path.join(work_dir, "subtle-ed25519.pem")
    public_pem = os.path.join(work_dir, "subtle-ed25519-pub.pem")
    crypto_cases.openssl("genpkey", "-algorithm", "ed25519", "-out", private_pem)
    crypto_cases.openssl("pkey", "-in", private_pem, "-pubout", "-out", public_pem)
    pkcs8 = crypto_cases.openssl("pkey", "-in", private_pem, "-outform", "DER")
    signed = crypto_cases.run(conn, project, ED25519_SIGN, {"pkcs8": base64.b64encode(pkcs8).decode(), "data": DATA})
    data_path = os.path.join(work_dir, "subtle-data.txt")
    signature_path = os.path.join(work_dir, "subtle-ed25519.sig")
    with open(data_path, "wb") as out:
        out.write(DATA.encode())
    with open(signature_path, "wb") as out:
        out.write(base64.b64decode(signed.get("result") or ""))
    verified = subprocess.run(["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", public_pem, "-rawin", "-in",
                               data_path, "-sigfile", signature_path], capture_output=True, text=True)
    check("an Ed25519 signature from crypto.subtle (openssl pkcs8 key) verifies with openssl pkeyutl",
          "Signature Verified Successfully" in verified.stdout, f"script {signed} openssl {verified.stdout!r}")

    ec = os.path.join(work_dir, "subtle-ec.pem")
    crypto_cases.openssl("ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", ec)
    spki = crypto_cases.openssl("ec", "-in", ec, "-pubout", "-outform", "DER")
    raw = crypto_cases.raw_from_der(crypto_cases.openssl("dgst", "-sha256", "-sign", ec, data_path), 32)
    check_result("an openssl ES256 signature verifies through crypto.subtle with an spki key",
                 crypto_cases.run(conn, project, ES256_VERIFY, {"spki": base64.b64encode(spki).decode(),
                                                                "signature": base64.b64encode(raw).decode(),
                                                                "data": DATA}), True)

    check_result("a JWT signs, is matched to its JWKS key by kid and verifies (subtle and crypto.verify)",
                 crypto_cases.run(conn, project, JWT_FLOW), [True, True, False, "ada"])
    check_result("Web Crypto failures reject with DOMException names a script can catch",
                 crypto_cases.run(conn, project, ERRORS),
                 ["NotSupportedErrortrue", "DataErrortrue", "SyntaxErrortrue", "TypeErrorfalse"])
