import argparse
import datetime
import json
import os
import re
import statistics
import sys
import time
from typing import Dict, List, Optional

from express_client import base_url
from phase_cpu import parse_usage_usec
from run_bench import MIB, RESULTS, compose, cpu_stat_reader, docker_cpus, profiles, resource_env, write_mpp_config

ENGINES = ("mpp", "postgres", "mysql", "mongo")
LABELS = {"mpp": "MPP", "postgres": "Express + PostgreSQL", "mysql": "Express + MySQL", "mongo": "Express + MongoDB"}
TESTS = {"read": "Read one document by id", "list20": "List 20 documents by an indexed field",
         "list100": "List 100 documents by an indexed field", "save": "Save one document"}
READS = ("read", "list100", "list20")
CONTAINER_MEMORY = 4096 * MIB
HEAP_PERCENT = 25
CACHES = {"MYSQL_BUFFER_POOL": "1024M", "MONGO_CACHE_GB": "1.00", "MPP_HEAP_PERCENT": str(HEAP_PERCENT),
          "MPP_JAVA_OPTS": "-XX:G1PeriodicGCInterval=60000 -Djdk.nio.maxCachedBufferSize=262144"}
CATEGORY_SIZE = 100
MIN_DOCS = 1000
WARMUP_CLIENTS = 16
MIN_WARMUP_S = 3
SETTLE_S = 5
RESULT = re.compile(r"^RESULT (.*)$", re.MULTILINE)
COUNT = re.compile(r"^COUNT (\d+)$", re.MULTILINE)


def parse_result(output: str) -> Dict[str, float]:
    match = RESULT.search(output)
    if match is None:
        raise RuntimeError(f"wrk printed no result:\n{output}")
    return {key: float(value) for key, value in (pair.split("=") for pair in match.group(1).split())}


def rotated(items: List[str], turn: int) -> List[str]:
    shift = turn % len(items)
    return items[shift:] + items[:shift]


def _run(env: Dict[str, str], *command: str) -> str:
    result = compose(env, "--profile", "client", "run", "--rm", "-T", *command, capture=True, check=False)
    if result.returncode != 0:
        raise RuntimeError(f"{' '.join(command)} failed:\n{result.stdout}\n{result.stderr}")
    return result.stdout


def _client(env: Dict[str, str], *args: str) -> str:
    return _run(env, "bench", "python", "-u", "express_client.py", *args)


def _count(env: Dict[str, str], engine: str) -> int:
    match = COUNT.search(_client(env, "count", engine))
    if match is None:
        raise RuntimeError(f"could not count the documents of {engine}")
    return int(match.group(1))


def _wrk(env: Dict[str, str], host: str, test: str, clients: int, seconds: int, docs: int) -> Dict[str, float]:
    return parse_result(_run(env, "wrk", "-t", str(min(2, clients)), "-c", str(clients), "-d", f"{seconds}s", "-s",
                             "/requests.lua", base_url(host), "--", test, str(docs),
                             str(docs // CATEGORY_SIZE)))


def _cpu_usec(env: Dict[str, str], services: List[str]) -> int:
    total = 0
    for service in services:
        usage = parse_usage_usec(cpu_stat_reader(env, service)())
        if usage is None:
            raise RuntimeError(f"could not read the CPU usage of {service}")
        total += usage
    return total


def _measure(env: Dict[str, str], engine: str, services: List[str], test: str, clients: int, args) -> dict:
    host = services[0]
    saved_before = _count(env, engine) if test == "save" else 0
    cpu_before = _cpu_usec(env, services)
    result = _wrk(env, host, test, clients, args.seconds, args.docs)
    cores = (_cpu_usec(env, services) - cpu_before) / result["us"]
    saved = _count(env, engine) - saved_before if test == "save" else None
    return {"engine": engine, "test": test, "clients": clients,
            "requests_per_s": result["requests"] / result["us"] * 1e6, "cores": cores,
            "p50_ms": result["p50"], "p99_ms": result["p99"], "max_ms": result["max"],
            "bad_status": int(result["bad_status"]), "dropped": int(result["dropped"]),
            "unanswered_saves": None if saved is None else saved - int(result["requests"])}


def problems(row: dict) -> List[str]:
    found = []
    if row["bad_status"]:
        found.append(f"{row['bad_status']} error statuses")
    extra = row["unanswered_saves"]
    if extra is not None and not 0 <= extra <= row["clients"] + row["dropped"]:
        found.append(f"{extra} more documents stored than saves answered")
    return found


def _bench(env: Dict[str, str], engine: str, services: List[str], workers: Optional[int], args) -> List[dict]:
    _client(env, "check", services[0], "--docs", str(args.docs))
    warmup = max(MIN_WARMUP_S, args.seconds)
    for test in READS:
        _wrk(env, services[0], test, WARMUP_CLIENTS, warmup, args.docs)
    rows = []
    for test in (*READS, "save"):
        if test == "save":
            _wrk(env, services[0], test, WARMUP_CLIENTS, warmup, args.docs)
        for clients in args.clients:
            row = {"workers": workers, **_measure(env, engine, services, test, clients, args)}
            rows.append(row)
            print(json.dumps(row), flush=True)
    return rows


def _run_engine(env: Dict[str, str], engine: str, args) -> List[dict]:
    active = profiles([engine, "express"])
    compose(env, *active, "down", "-v")
    try:
        compose(env, *active, "up", "-d", engine)
        _client(env, "load", engine, "--docs", str(args.docs))
        time.sleep(SETTLE_S)
        if engine == "mpp":
            return _bench(env, engine, ["mpp"], None, args)
        rows = []
        for workers in args.workers:
            worker_env = {**env, "EXPRESS_ENGINE": engine, "EXPRESS_WORKERS": str(workers)}
            compose(worker_env, *active, "up", "-d", "--force-recreate", "--no-deps", "express")
            rows += _bench(worker_env, engine, ["express", engine], workers, args)
        return rows
    finally:
        compose(env, *active, "down", "-v")


def medians(rows: List[dict]) -> Dict[tuple, dict]:
    groups: Dict[tuple, List[dict]] = {}
    for row in rows:
        groups.setdefault((row["test"], row["clients"], row["engine"], row["workers"]), []).append(row)
    best: Dict[tuple, dict] = {}
    for (test, clients, engine, workers), group in groups.items():
        summary = {key: statistics.median(row[key] for row in group)
                   for key in ("requests_per_s", "cores", "p50_ms", "p99_ms")}
        summary["workers"] = workers
        current = best.get((test, clients, engine))
        if current is None or summary["requests_per_s"] > current["requests_per_s"]:
            best[test, clients, engine] = summary
    return best


def _cell(summary: Optional[dict], fastest: float) -> str:
    if summary is None:
        return "—"
    rate = f"{summary['requests_per_s']:,.0f}"
    rate = f"**{rate}**" if summary["requests_per_s"] == fastest else rate
    return f"{rate} ({summary['cores']:.1f} cores, p99 {summary['p99_ms']:.2f} ms)"


def render(rows: List[dict]) -> str:
    best = medians(rows)
    engines = [engine for engine in ENGINES if any(row["engine"] == engine for row in rows)]
    lines = ["## MPP against Express", "",
             "Median requests per second. Each Express cell is its fastest worker count.", ""]
    for clients in sorted({int(row["clients"]) for row in rows}):
        lines += [f"### {clients} client{'s' if clients > 1 else ''}", "",
                  "| | " + " | ".join(LABELS[engine] for engine in engines) + " |",
                  "|---|" + "---:|" * len(engines)]
        for test, label in TESTS.items():
            cells = [best.get((test, clients, engine)) for engine in engines]
            fastest = max([0.0, *(float(cell["requests_per_s"]) for cell in cells if cell)])
            lines.append(f"| {label} | " + " | ".join(_cell(cell, fastest) for cell in cells) + " |")
        lines.append("")
    lines.append(f"Dropped connections: {sum(row['dropped'] for row in rows)}")
    for row in rows:
        for problem in problems(row):
            lines.append(f"PROBLEM: {row['engine']} {row['test']} with {row['clients']} clients: {problem}")
    return "\n".join(lines) + "\n"


def _numbers(text: str) -> List[int]:
    values = [int(part) for part in text.split(",")]
    if not values or min(values) < 1:
        raise argparse.ArgumentTypeError("expected positive numbers separated by commas")
    return values


def _parse(argv: List[str]):
    parser = argparse.ArgumentParser(
        description="Benchmark mpp's HTTP entrypoints against the same endpoints in Express in front of other engines.")
    parser.add_argument("--engines", default=",".join(ENGINES))
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--seconds", type=int, default=10, help="length of each measurement")
    parser.add_argument("--clients", type=_numbers, default=[1, 4, 16])
    parser.add_argument("--workers", type=_numbers, default=[4, 8], help="Express cluster sizes to try")
    parser.add_argument("--docs", type=int, default=100_000)
    parser.add_argument("--cpus", type=int, default=8, help="CPUs shared by the server side; wrk gets the rest")
    parser.add_argument("--no-build", action="store_true")
    return parser.parse_args(argv)


def main(argv: List[str]) -> int:
    args = _parse(argv)
    engines = [name.strip() for name in args.engines.split(",") if name.strip()]
    unknown = [name for name in engines if name not in ENGINES]
    if unknown or not engines:
        print(f"unknown engine(s): {', '.join(unknown) or 'none given'}; choose from {', '.join(ENGINES)}")
        return 2
    if args.docs < MIN_DOCS or args.docs % CATEGORY_SIZE or args.rounds < 1 or args.seconds < 1:
        print(f"--docs must be a multiple of {CATEGORY_SIZE} from {MIN_DOCS} up; --rounds and --seconds at least 1")
        return 2
    host_cpus = docker_cpus()
    if args.cpus >= host_cpus:
        print(f"--cpus {args.cpus} leaves no CPU for wrk: Docker has {host_cpus}")
        return 2
    env = {**resource_env(args.cpus, CONTAINER_MEMORY, host_cpus, True), **CACHES}
    write_mpp_config(CONTAINER_MEMORY, True, HEAP_PERCENT)
    if not args.no_build:
        compose(env, *profiles([*(["mpp"] if "mpp" in engines else []), "express", "client"]), "build")
    run_dir = os.path.join(RESULTS, f"express-{datetime.datetime.now():%Y%m%d-%H%M%S}")
    os.makedirs(run_dir)
    rows: List[dict] = []
    for turn in range(args.rounds):
        for engine in rotated(engines, turn):
            print(f"\n=== round {turn + 1}: {LABELS[engine]} ===", flush=True)
            rows += [{"round": turn + 1, **row} for row in _run_engine(env, engine, args)]
            with open(os.path.join(run_dir, "rows.json"), "w") as handle:
                json.dump(rows, handle, indent=2)
    summary = render(rows)
    with open(os.path.join(run_dir, "summary.md"), "w") as handle:
        handle.write(summary)
    print(f"\n{summary}\nResults: {run_dir}")
    return 1 if any(problems(row) for row in rows) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
