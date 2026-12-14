import json
import os
import shutil
import tempfile

from base_utils import Conn, check, check_status, section

PROJECT = "client_res"
PUSHED = "client_res_push"
SECRET_VALUE = "sk_dump_secret_4c1e9a"
COUNTER_SOURCE = "let calls = 0;\nexport function next() { calls += 1; return calls; }\n"
USE_THEM = ("import resources from 'resources';\nconst counter = resources.get('resCounter');\n"
            "const first = await counter.next();\nconst second = await counter.next();\n"
            "return [resources.get('resFlags').beta, first, second];")
READ_KEY = "import resources from 'resources';\nreturn resources.get('resKey') === '" + SECRET_VALUE + "';"


def _listed(conn: Conn, project: str) -> dict:
    reply = conn.send({"type": "LIST_RESOURCES", "projectName": project, "includeValues": True})
    return {resource.get("name"): resource for resource in reply.get("resources") or []}


def _save(conn: Conn, project: str, name: str, kind: str, **fields) -> dict:
    return conn.send({"type": "SAVE_RESOURCE", "projectName": project, "name": name, "kind": kind, **fields})


def _run(conn: Conn, project: str, script: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "projectName": project, "script": script})


def _seed(port: int):
    with Conn.authenticated(port=port) as conn:
        check_status(f"create {PROJECT}", conn.send({"type": "CREATE_PROJECT", "projectName": PROJECT}), "OK")
        check_status("save a config", _save(conn, PROJECT, "resFlags", "config", value={"beta": True},
                                            description="flags"), "OK")
        check_status("save a secret", _save(conn, PROJECT, "resKey", "secret", value=SECRET_VALUE), "OK")
        check_status("save a service", _save(conn, PROJECT, "resCounter", "service", source=COUNTER_SOURCE,
                                             options={"callTimeoutMs": 4000}), "OK")


def _dump_and_restore(cwd: str, client, source_port: int, target_port: int):
    section("--dump carries configs and services, never a secret")
    dumped = client(cwd, "--dump", "--projects", PROJECT)
    check("the dump exits 0", dumped.returncode == 0, dumped.stderr.decode())
    lines = [json.loads(line) for line in dumped.stdout.decode().splitlines()]
    saved = {line.get("name"): line for line in lines if line.get("type") == "SAVE_RESOURCE"}
    check("the config and the service are dumped", set(saved) == {"resFlags", "resCounter"}, str(sorted(saved)))
    check("the service keeps its source and options", saved.get("resCounter", {}).get("source") == COUNTER_SOURCE
          and saved.get("resCounter", {}).get("options") == {"callTimeoutMs": 4000}, str(saved.get("resCounter")))
    check("the secret's name and value are nowhere in the dump",
          b"resKey" not in dumped.stdout and SECRET_VALUE.encode() not in dumped.stdout)
    check("stderr names the secret to set again",
          f"note: the secret {PROJECT}.resKey was not dumped" in dumped.stderr.decode(), dumped.stderr.decode())
    restored = client(cwd, "--restore", port=target_port, stdin=dumped.stdout)
    check("the restore exits 0", restored.returncode == 0, restored.stderr.decode())
    with Conn.authenticated(port=source_port) as source, Conn.authenticated(port=target_port) as target:
        on_target = _listed(target, PROJECT)
        on_source = _listed(source, PROJECT)
        check("the target holds the config's value", on_target.get("resFlags", {}).get("value") == {"beta": True}
              and on_target.get("resFlags", {}).get("description") == "flags", str(on_target.get("resFlags")))
        check("the target holds the service's source", on_target.get("resCounter", {}).get("source")
              == on_source.get("resCounter", {}).get("source"), str(on_target.get("resCounter")))
        check("the secret is not on the target", "resKey" not in on_target, str(sorted(on_target)))
        ran = _run(target, PROJECT, USE_THEM)
        check("a script on the target reads the config and calls the service", ran.get("result") == [True, 1, 2],
              json.dumps(ran)[:300])


def _write(root: str, files: dict):
    for relative, content in files.items():
        path = os.path.join(root, *relative.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as fp:
            fp.write(content)


def _push(cwd: str, client, port: int, mirror: str):
    section("--push saves resources from resources/")
    _write(mirror, {
        "resources/resFlags.json": json.dumps({"kind": "config", "value": {"beta": True}}),
        "resources/resCounter.json": json.dumps({"name": "resCounter", "kind": "service", "description": "counter"}),
        "resources/resCounter.js": COUNTER_SOURCE,
    })
    pushed = client(cwd, "--push", mirror, "--project", PUSHED, port=port)
    check("--push of a config and a new service exits 0", pushed.returncode == 0, pushed.stderr.decode())
    with Conn.authenticated(port=port) as conn:
        listed = _listed(conn, PUSHED)
        check("the config was saved", listed.get("resFlags", {}).get("value") == {"beta": True}, str(listed))
        counter = listed.get("resCounter", {})
        check("the service was created by one save from both files", counter.get("source") == COUNTER_SOURCE
              and counter.get("description") == "counter" and counter.get("version") == 1, str(counter))
        check("and it runs", _run(conn, PUSHED, USE_THEM).get("result") == [True, 1, 2])

        _write(mirror, {"resources/resKey.json": json.dumps({"kind": "secret", "description": "pushed"})})
        refused = client(cwd, "--push", mirror, "--project", PUSHED, port=port)
        check("a new secret is refused before anything is sent", refused.returncode == 1
              and "nothing was pushed: resources/resKey.json: a secret is created with a client"
              in refused.stderr.decode(), refused.stderr.decode())
        check("so nothing was saved", _listed(conn, PUSHED).get("resFlags", {}).get("version") == 1)

        check_status("set the secret with a client", _save(conn, PUSHED, "resKey", "secret", value=SECRET_VALUE), "OK")
        again = client(cwd, "--push", mirror, "--project", PUSHED, port=port)
        check("an existing secret's description pushes", again.returncode == 0
              and _listed(conn, PUSHED).get("resKey", {}).get("description") == "pushed", again.stderr.decode())
        check("and keeps its sealed value", _run(conn, PUSHED, READ_KEY).get("result") is True)

        _write(mirror, {"resources/resKey.json": json.dumps({"kind": "secret", "value": "leak"})})
        leaky = client(cwd, "--push", mirror, "--project", PUSHED, port=port)
        check("a secret's value in the mirror is refused", leaky.returncode == 1
              and "a secret's value never goes in the mirror" in leaky.stderr.decode(), leaky.stderr.decode())


def test_resources_ride_dump_and_push(cwd: str, client, source_port: int, target_port: int):
    mirror = tempfile.mkdtemp(prefix="mpp-push-resources-")
    try:
        _seed(source_port)
        _dump_and_restore(cwd, client, source_port, target_port)
        _push(cwd, client, source_port, mirror)
    finally:
        shutil.rmtree(mirror, ignore_errors=True)
        for port in (source_port, target_port):
            with Conn.authenticated(port=port) as conn:
                for project in (PROJECT, PUSHED):
                    conn.send({"type": "DROP_PROJECT", "projectName": project})
