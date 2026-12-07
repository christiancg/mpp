import base64
import gzip
import zlib

import base_utils as bu
from base_utils import check, check_result, section

TEXT = ("MPP ☕ zlib " * 400).encode()


def run(conn: bu.Conn, project: str, script: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


UNPACK = 'import zlib from "zlib";\nimport args from "args";\n' \
         'return zlib[args.fn](Buffer.from(args.data, "base64")).toString("base64");'
PACK = 'import zlib from "node:zlib";\nimport args from "args";\n' \
       'return zlib[args.fn](Buffer.from(args.data, "base64"), { level: 9 }).toString("base64");'


def raw_deflate(data: bytes) -> bytes:
    compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
    return compressor.compress(data) + compressor.flush()


def raw_inflate(data: bytes) -> bytes:
    return zlib.decompress(data, -15)


def test_zlib(conn: bu.Conn, project: str):
    section("zlib interoperates with Python's gzip and zlib")
    encoded = base64.b64encode(TEXT).decode()
    for label, fn, packer in [("gunzipSync reads Python's gzip", "gunzipSync", gzip.compress),
                              ("inflateSync reads Python's zlib", "inflateSync", zlib.compress),
                              ("inflateRawSync reads Python's raw deflate", "inflateRawSync", raw_deflate),
                              ("unzipSync detects gzip", "unzipSync", gzip.compress),
                              ("unzipSync detects zlib", "unzipSync", zlib.compress)]:
        check_result(label, run(conn, project, UNPACK, {"fn": fn, "data": base64.b64encode(packer(TEXT)).decode()}),
                     encoded)
    for label, fn, unpacker in [("Python's gzip reads gzipSync", "gzipSync", gzip.decompress),
                                ("Python's zlib reads deflateSync", "deflateSync", zlib.decompress),
                                ("Python's raw inflate reads deflateRawSync", "deflateRawSync", raw_inflate)]:
        response = run(conn, project, PACK, {"fn": fn, "data": encoded})
        packed = base64.b64decode(response.get("result") or "")
        check(label + " (level 9, under a tenth of the size)",
              response.get("status") == "OK" and unpacker(packed) == TEXT and len(packed) < len(TEXT) // 10,
              f"got {response.get('status')} {response.get('message')!r}, {len(packed)} bytes")
    check_result("crc32 equals Python's zlib.crc32",
                 run(conn, project, 'import { crc32 } from "zlib";\nimport args from "args";\n'
                                    'return crc32(Buffer.from(args.data, "base64"));', {"data": encoded}),
                 zlib.crc32(TEXT))
