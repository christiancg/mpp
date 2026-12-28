import base64
import os
import subprocess

import base_utils as bu
from base_utils import check, check_result, section

DATA = "header.payload ☕"


def run(conn: bu.Conn, project: str, script: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


def openssl(*arguments: str) -> bytes:
    return subprocess.run(["openssl", *arguments], check=True, capture_output=True).stdout


def der_from_raw(raw: bytes) -> bytes:
    half = len(raw) // 2

    def integer(value: bytes) -> bytes:
        value = value.lstrip(b"\0") or b"\0"
        if value[0] & 0x80:
            value = b"\0" + value
        return bytes([0x02, len(value)]) + value

    body = integer(raw[:half]) + integer(raw[half:])
    return bytes([0x30, len(body)]) + body


def raw_from_der(der: bytes, size: int) -> bytes:
    position = 2
    parts = []
    for _ in range(2):
        length = der[position + 1]
        parts.append(der[position + 2:position + 2 + length].lstrip(b"\0").rjust(size, b"\0"))
        position += 2 + length
    return b"".join(parts)


def read(path: str) -> str:
    with open(path) as pem:
        return pem.read()


def keys(work_dir: str) -> dict:
    files = {name: os.path.join(work_dir, f"sign-{name}.pem") for name in ("rsa", "rsa-pub", "ec", "ec-pub")}
    openssl("genrsa", "-traditional", "-out", files["rsa"], "2048")
    openssl("rsa", "-in", files["rsa"], "-pubout", "-out", files["rsa-pub"])
    openssl("ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", files["ec"])
    openssl("ec", "-in", files["ec"], "-pubout", "-out", files["ec-pub"])
    data = os.path.join(work_dir, "sign-data.txt")
    with open(data, "wb") as out:
        out.write(DATA.encode())
    return {"files": files, "data": data}


SIGN = 'import args from "args";\nreturn crypto.sign(args.alg, args.key, args.data, args.encoding);'
VERIFY = 'import args from "args";\nreturn crypto.verify(args.alg, args.key, args.data, args.signature, args.encoding);'


def test_binary_inputs(conn: bu.Conn, project: str):
    section("crypto reads the bytes of a DataView and an ArrayBuffer")
    check_result("hash, hmac keys and encrypt treat every binary kind alike",
                 run(conn, project,
                     "const typed = Uint8Array.from({ length: 16 }, (_, i) => i);\n"
                     "const iv = new Uint8Array(12);\n"
                     "const kinds = [typed, typed.buffer, new DataView(typed.buffer)];\n"
                     "const distinct = f => new Set(kinds.map(f)).size;\n"
                     "return [distinct(k => crypto.hash('sha256', k)), distinct(k => crypto.hmac('sha256', k, 'x')),\n"
                     "  distinct(k => crypto.encrypt('aes-128-gcm', typed, k, { iv, encoding: 'hex' })),\n"
                     "  crypto.decrypt('aes-128-gcm', typed, crypto.encrypt('aes-128-gcm', typed, kinds[2], { iv }), { iv })"
                     ".toString('hex')];"), [1, 1, 1, bytes(range(16)).hex()])


def test_crypto_signatures(conn: bu.Conn, project: str, work_dir: str):
    test_binary_inputs(conn, project)
    section("crypto.sign / crypto.verify interoperate with openssl")
    material = keys(work_dir)
    files, data = material["files"], material["data"]
    expected = openssl("dgst", "-sha256", "-sign", files["rsa"], data).hex()
    check_result("RS256 (PKCS#1 RSA key) equals openssl dgst -sign byte for byte",
                 run(conn, project, SIGN, {"alg": "RS256", "key": read(files["rsa"]), "data": DATA}), expected)

    pss = openssl("dgst", "-sha256", "-sigopt", "rsa_padding_mode:pss", "-sigopt", "rsa_pss_saltlen:32",
                  "-sigopt", "rsa_mgf1_md:sha256", "-sign", files["rsa"], data)
    check_result("an openssl PS256 signature verifies in a script",
                 run(conn, project, VERIFY, {"alg": "PS256", "key": read(files["rsa-pub"]), "data": DATA,
                                             "signature": pss.hex()}), True)
    check_result("… and fails for another message",
                 run(conn, project, VERIFY, {"alg": "PS256", "key": read(files["rsa-pub"]), "data": DATA + "!",
                                             "signature": pss.hex()}), False)

    signed = run(conn, project, SIGN, {"alg": "ES256", "key": read(files["ec"]), "data": DATA})
    raw = bytes.fromhex(signed.get("result") or "")
    check("ES256 from a script is 64 raw bytes (r and s)", len(raw) == 64, f"got {signed}")
    der = os.path.join(work_dir, "sign-es256.der")
    with open(der, "wb") as out:
        out.write(der_from_raw(raw))
    verified = subprocess.run(["openssl", "dgst", "-sha256", "-verify", files["ec-pub"], "-signature", der, data],
                              capture_output=True, text=True)
    check("… and, as DER, verifies with openssl dgst -verify", verified.stdout.strip() == "Verified OK",
          f"openssl said {verified.stdout!r} {verified.stderr!r}")
    from_openssl = raw_from_der(openssl("dgst", "-sha256", "-sign", files["ec"], data), 32)
    check_result("an openssl ES256 signature, converted to raw r and s, verifies in a script",
                 run(conn, project, VERIFY, {"alg": "ES256", "key": read(files["ec-pub"]), "data": DATA,
                                             "signature": from_openssl.hex()}), True)

    jwt = run(conn, project, 'import args from "args";\n'
                             'const segment = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");\n'
                             'const input = segment({ alg: "RS256", typ: "JWT" }) + "." + segment({ sub: "mpp" });\n'
                             'return input + "." + crypto.sign("RS256", args.key, input, "base64url");',
              {"key": read(files["rsa"])}).get("result") or ""
    header_payload, _, signature = jwt.rpartition(".")
    padded = signature + "=" * (-len(signature) % 4)
    signature_file = os.path.join(work_dir, "sign-jwt.sig")
    with open(signature_file, "wb") as out:
        out.write(base64.urlsafe_b64decode(padded))
    jwt_verified = subprocess.run(["openssl", "dgst", "-sha256", "-verify", files["rsa-pub"], "-signature",
                                   signature_file], input=header_payload.encode(), capture_output=True, text=False)
    check("a JWT signed in a script verifies with openssl", jwt_verified.stdout.strip() == b"Verified OK",
          f"jwt={jwt!r} openssl={jwt_verified.stdout!r}")

    refused = run(conn, project, SIGN, {"alg": "HS256", "key": read(files["rsa"]), "data": DATA})
    check("an unsupported algorithm is a TypeError", refused.get("status") == "ERROR"
          and "unsupported algorithm 'HS256'" in (refused.get("message") or ""), f"got {refused}")
