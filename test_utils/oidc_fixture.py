import base64
import hashlib
import http.server
import json
import math
import secrets
import threading
import urllib.parse

SMALL_PRIMES = [p for p in range(3, 2000, 2) if all(p % d for d in range(3, int(p ** 0.5) + 1, 2))]
SHA256_DIGEST_INFO = bytes.fromhex("3031300d060960864801650304020105000420")
CLIENT_ID = "example-client"
CLIENT_SECRET = "example-client-secret"
MAIL_KEY = "example-mail-key"


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _int_bytes(value: int) -> bytes:
    return value.to_bytes((value.bit_length() + 7) // 8, "big")


def _probably_prime(candidate: int, rounds: int = 40) -> bool:
    odd, twos = candidate - 1, 0
    while odd % 2 == 0:
        odd //= 2
        twos += 1
    for _ in range(rounds):
        witness = pow(secrets.randbelow(candidate - 3) + 2, odd, candidate)
        if witness in (1, candidate - 1):
            continue
        for _ in range(twos - 1):
            witness = pow(witness, 2, candidate)
            if witness == candidate - 1:
                break
        else:
            return False
    return True


def _prime(bits: int) -> int:
    while True:
        candidate = secrets.randbits(bits) | (1 << (bits - 1)) | 1
        if all(candidate % small for small in SMALL_PRIMES) and _probably_prime(candidate):
            return candidate


class RsaKey:
    def __init__(self, kid: str, bits: int = 2048):
        self.kid = kid
        self.e = 65537
        while True:
            p, q = _prime(bits // 2), _prime(bits // 2)
            totient = (p - 1) * (q - 1)
            if p != q and math.gcd(self.e, totient) == 1 and (p * q).bit_length() == bits:
                break
        self.n = p * q
        self.d = pow(self.e, -1, totient)

    def sign(self, message: bytes) -> bytes:
        size = (self.n.bit_length() + 7) // 8
        digest_info = SHA256_DIGEST_INFO + hashlib.sha256(message).digest()
        padded = b"\x00\x01" + b"\xff" * (size - len(digest_info) - 3) + b"\x00" + digest_info
        return pow(int.from_bytes(padded, "big"), self.d, self.n).to_bytes(size, "big")

    def jwk(self) -> dict:
        return {"kty": "RSA", "n": b64url(_int_bytes(self.n)), "e": b64url(_int_bytes(self.e)), "kid": self.kid,
                "alg": "RS256", "use": "sig"}

    def jwt(self, claims: dict) -> str:
        head = b64url(json.dumps({"alg": "RS256", "kid": self.kid, "typ": "JWT"}).encode())
        body = b64url(json.dumps(claims).encode())
        return f"{head}.{body}.{b64url(self.sign(f'{head}.{body}'.encode()))}"


class OidcProvider:
    def __init__(self, now_seconds):
        self.key = RsaKey("k1")
        self.impostor = RsaKey("k1")
        self.codes = {}
        self.mails = []
        self.token_requests = []
        self.sign_with_impostor = False
        self.email_verified = True
        provider = self

        # noinspection PyPep8Naming
        class Handler(http.server.BaseHTTPRequestHandler):
            # noinspection PyShadowingBuiltins
            def log_message(self, format, *args):
                pass

            def reply(self, status: int, payload=None, location: str | None = None):
                body = b"" if payload is None else json.dumps(payload).encode()
                self.send_response(status)
                if location is not None:
                    self.send_header("location", location)
                self.send_header("content-type", "application/json")
                self.send_header("content-length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def read_body(self) -> bytes:
                return self.rfile.read(int(self.headers.get("content-length") or 0))

            def do_GET(self):
                url = urllib.parse.urlsplit(self.path)
                if url.path == "/jwks":
                    self.reply(200, {"keys": [provider.key.jwk()]})
                elif url.path == "/authorize":
                    self.reply(302, location=provider.authorize(dict(urllib.parse.parse_qsl(url.query))))
                else:
                    self.reply(404, {})

            def do_POST(self):
                if self.path == "/token":
                    status, payload = provider.token(self.headers.get("content-type") or "", self.read_body())
                    self.reply(status, payload)
                elif self.path == "/send" and self.headers.get("authorization") == f"Bearer {MAIL_KEY}":
                    provider.mails.append(json.loads(self.read_body()))
                    self.reply(200, {"id": len(provider.mails)})
                else:
                    self.reply(401 if self.path == "/send" else 404, {})

        self.now_seconds = now_seconds
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def authorize(self, params: dict) -> str:
        code = secrets.token_hex(16)
        self.codes[code] = params
        query = urllib.parse.urlencode({"code": code, "state": params.get("state", "")})
        return f"{params.get('redirect_uri')}?{query}"

    def token(self, content_type: str, raw: bytes) -> tuple[int, dict]:
        form = dict(urllib.parse.parse_qsl(raw.decode()))
        self.token_requests.append(form)
        grant = self.codes.pop(form.get("code"), None)
        challenge = b64url(hashlib.sha256((form.get("code_verifier") or "").encode()).digest())
        valid = (grant is not None and content_type.startswith("application/x-www-form-urlencoded")
                 and form.get("client_secret") == CLIENT_SECRET and form.get("client_id") == CLIENT_ID
                 and grant.get("code_challenge_method") == "S256" and grant.get("code_challenge") == challenge
                 and form.get("redirect_uri") == grant.get("redirect_uri"))
        if grant is None or not valid:
            return 400, {"error": "invalid_grant"}
        now = self.now_seconds()
        claims = {"iss": self.base, "aud": CLIENT_ID, "sub": "g-" + grant.get("login_hint", "ann"),
                  "email": grant.get("login_hint", "ann@example.com"), "email_verified": self.email_verified,
                  "nonce": grant.get("nonce"), "name": "Ann", "iat": now, "exp": now + 300}
        signer = self.impostor if self.sign_with_impostor else self.key
        return 200, {"access_token": "unused", "token_type": "Bearer", "id_token": signer.jwt(claims)}

    def stop(self):
        self.server.shutdown()
        self.server.server_close()
