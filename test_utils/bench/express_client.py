import argparse
import json
import sys
import time
import urllib.error
import urllib.request

from engines import create
from engines.base import COLLECTION, Engine
from engines.mpp_engine import PROJECT, MppEngine
from engines.sql_engines import PostgresEngine
from workload import Settings, category, make_doc

READY_TIMEOUT_S = 300
HTTP_READY_TIMEOUT_S = 60
LISTED_CATEGORY = 7
SCHEME = "http"
HTTP_PORT = 8990
IMPORTS = 'import db from "db";\nimport args from "args";\n'
ENTRYPOINTS = (
    ("getDoc", "GET", "/docs/{id}",
     'const doc = db.findById(db.name, "docs", args.pathParams.id);\n'
     'return doc === null ? {status: 404, body: {message: "not found"}} : {status: 200, body: doc};'),
    ("listDocs", "GET", "/docs",
     'return db.aggregate(db.name, "docs", [\n'
     '  {type: "FILTER", operator: {fieldOperatorType: "EQUALS", field: "category", value: args.query.category}},\n'
     '  {type: "LIMIT", limit: Number(args.query.limit)},\n'
     ']);'),
    ("saveDoc", "POST", "/docs",
     'const saved = db.save(db.name, "docs", args.body);\n'
     'return {status: 201, body: {_id: saved._id}};'),
)


def base_url(host: str) -> str:
    return f"{SCHEME}://{host}:{HTTP_PORT}"


def settings_for(docs: int) -> Settings:
    return Settings(docs=docs, batch=500, payload=512, concurrency=1, ops_scale=1.0, warmup=0.0, seed=42,
                    durability="synced")


def load(engine: Engine, docs: int) -> None:
    settings = settings_for(docs)
    engine.setup()
    for start in range(0, docs, settings.batch):
        engine.bulk_insert([make_doc(f"d{n}", n, settings) for n in range(start, min(start + settings.batch, docs))])
    if isinstance(engine, MppEngine):
        for name, method, path, body in ENTRYPOINTS:
            engine.save_entrypoint(name, method, path, IMPORTS + body)
    if isinstance(engine, PostgresEngine):
        engine.cursor.execute(f"VACUUM ANALYZE {COLLECTION}")


def call(url: str, body=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        return error.code, None


def wait_http(url: str) -> None:
    deadline = time.monotonic() + HTTP_READY_TIMEOUT_S
    while True:
        try:
            if call(url)[0] == 200:
                return
        except OSError:
            pass
        if time.monotonic() > deadline:
            raise RuntimeError(f"{url} did not answer 200 within {HTTP_READY_TIMEOUT_S}s")
        time.sleep(1)


def expect(condition: bool, message: str) -> None:
    if not condition:
        raise RuntimeError(message)


def check(host: str, docs: int) -> None:
    settings = settings_for(docs)
    base = f"{base_url(host)}/{PROJECT}/docs"
    wait_http(f"{base}/d5")
    expected = make_doc("d5", 5, settings)
    status, doc = call(f"{base}/d5")
    expect((status, doc) == (200, expected), f"read by id answered {status} {doc}")
    expect(call(f"{base}/missing")[0] == 404, "a missing id did not answer 404")
    wanted = category(LISTED_CATEGORY)
    for limit in (20, 100):
        status, rows = call(f"{base}?category={wanted}&limit={limit}")
        expect(status == 200 and len(rows) == limit and all(row["category"] == wanted for row in rows),
               f"list of {limit} answered {status} with the wrong documents")
    status, saved = call(base, {**{k: v for k, v in expected.items() if k != "_id"}, "category": "check"})
    expect(status == 201, f"save answered {status}")
    status, doc = call(f"{base}/{saved['_id']}")
    expect((status, doc) == (200, {**expected, "_id": saved["_id"], "category": "check"}),
           f"the saved document read back as {status} {doc}")


def main(argv: list) -> int:
    parser = argparse.ArgumentParser(description="Load an engine, or check what an HTTP host in front of it answers.")
    parser.add_argument("action", choices=("load", "count", "check"))
    parser.add_argument("target", help="the engine to load or count, or the host to check")
    parser.add_argument("--docs", type=int, default=100_000)
    args = parser.parse_args(argv)
    if args.action == "check":
        check(args.target, args.docs)
        return 0
    engine = create(args.target, "synced")
    engine.wait_ready(READY_TIMEOUT_S)
    try:
        if args.action == "load":
            load(engine, args.docs)
        print(f"COUNT {engine.count_all()}")
    finally:
        engine.close()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
