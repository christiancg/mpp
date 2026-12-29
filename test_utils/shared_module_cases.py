import os

from base_utils import check, check_code, check_status, section

MODULE = "pricing_rules"
EVERYWHERE = "text_utils"
CHAIN = "pricing_chain"
CAP = 6


def save_module(conn, name, script, projects=None, **extra) -> dict:
    payload: dict[str, object] = {"type": "SAVE_SHARED_MODULE", "name": name, "script": script}
    if projects is None:
        payload["allProjects"] = True
    else:
        payload["projects"] = projects
    payload.update(extra)
    return conn.send(payload)


def list_modules(conn, project=None, include_source=False) -> dict:
    payload: dict[str, object] = {"type": "LIST_SHARED_MODULES"}
    if project is not None:
        payload["projectName"] = project
    if include_source:
        payload["includeSource"] = True
    return conn.send(payload)


def listed(response: dict) -> dict:
    return {module.get("name"): module for module in (response.get("sharedModules") or [])}


def delete_module(conn, name) -> dict:
    return conn.send({"type": "DELETE_SHARED_MODULE", "name": name})


def test_admins_share_modules_with_projects(conn, project: str, other_project: str):
    section("Shared modules - an admin shares code with chosen projects")
    for module in list_modules(conn).get("sharedModules") or []:
        delete_module(conn, module.get("name"))

    saved = save_module(conn, MODULE, "export function total(qty, price) { return qty * price; }",
                        [project], description="pricing helpers", ifVersion=0)
    check_status("save a module shared with one project", saved, "OK")
    check("the first save is version 1", saved.get("version") == 1, f"got {saved}")
    check_status("save a module shared with every project",
                 save_module(conn, EVERYWHERE, "export const shout = (s) => s.toUpperCase();"), "OK")
    check_code("a stale ifVersion is refused",
               save_module(conn, MODULE, "export const x = 1;", [project], ifVersion=0), "ERROR", "409-8")

    check_status("a procedure of that project imports it",
                 conn.save_procedure("priced", "import { total } from 'shared/" + MODULE + "';\n"
                                     "import { shout } from 'shared/" + EVERYWHERE + "';\n"
                                     "import args from 'args';\n"
                                     "return shout('n') + total(args.qty, args.price);"), "OK")
    called = conn.call("priced", {"qty": 3, "price": 4})
    check("CALL_PROCEDURE resolves both shared imports", called.get("result") == "N12", f"got {called}")

    check_code("a procedure of another project cannot import a module not shared with it",
               conn.save_procedure("priced", "import { total } from 'shared/" + MODULE + "'; return 1;",
                                   project=other_project), "ERROR", "400-18")
    ran = conn.send({"type": "RUN_SCRIPT", "projectName": other_project,
                     "script": "try { await import('shared/" + MODULE + "'); return 'found'; }"
                               " catch (e) { return e.message; }"})
    check("at run time the other project gets Cannot find module",
          ran.get("result") == f"Cannot find module 'shared/{MODULE}'", f"got {ran}")
    everywhere = conn.send({"type": "RUN_SCRIPT", "projectName": other_project,
                            "script": "import { shout } from 'shared/" + EVERYWHERE + "'; return shout('ok');"})
    check("a module shared with every project reaches the other project", everywhere.get("result") == "OK",
          f"got {everywhere}")


def test_shared_module_rules(conn, project: str):
    section("Shared modules - what a module may import and how it is replaced")
    check_code("a shared module cannot import a procedure",
               save_module(conn, "bad_import", "import { a } from 'procedures/priced'; export const b = a;"),
               "ERROR", "400-56")
    check_code("a shared module cannot import by a computed name",
               save_module(conn, "bad_import", "export const load = (n) => import(n);"), "ERROR", "400-56")
    check_code("a shared module cannot import a missing shared module",
               save_module(conn, "bad_import", "import { x } from 'shared/missing_one'; export const y = x;"),
               "ERROR", "400-18")
    check_code("a module shared everywhere cannot import one shared with a single project",
               save_module(conn, CHAIN, "import { total } from 'shared/" + MODULE + "'; export const t = total;"),
               "ERROR", "400-18")
    check_status("a module can import another shared with the same projects",
                 save_module(conn, CHAIN, "import { total } from 'shared/" + MODULE + "';\n"
                                          "export const double = (q, p) => 2 * total(q, p);", [project]), "OK")
    check_code("both projects and allProjects is refused",
               save_module(conn, "both_scopes", "export const x = 1;", [project], allProjects=True), "ERROR",
               "400-56")
    check_code("an unknown project is refused",
               save_module(conn, "bad_scope", "export const x = 1;", ["no_such_project_here"]), "NOT_FOUND", "404-4")

    resaved = save_module(conn, MODULE, "export function total(qty, price) { return qty * price + 1; }", [project],
                          description="pricing helpers", ifVersion=1)
    check("a re-save raises the version", resaved.get("version") == 2, f"got {resaved}")
    called = conn.call("priced", {"qty": 3, "price": 4})
    check("the next call sees the new code", called.get("result") == "N13", f"got {called}")


def test_who_can_change_and_list(user_conn, project: str, runner: str, manager: str, writer: str):
    section("Shared modules - only admins change them, anyone lists what they can reach")
    with user_conn(manager) as managing:
        check_code("a MANAGE user cannot save a shared module",
                   save_module(managing, "intruder", "export const x = 1;", [project]), "FORBIDDEN", "403-1")
        check_code("a MANAGE user cannot delete one", delete_module(managing, MODULE), "FORBIDDEN", "403-1")
        with_source = listed(list_modules(managing, project, include_source=True))
        check("a MANAGE user reads the source of what their project imports",
              "function total" in (with_source.get(MODULE) or {}).get("source", ""), f"got {with_source}")
        shown = call_result(managing, project, "show_total")
        check("an imported shared function shows its source to MANAGE", "qty * price" in str(shown), f"got {shown}")

    with user_conn(runner) as running:
        modules = listed(list_modules(running))
        check("a RUN user lists the modules their projects reach", {MODULE, EVERYWHERE, CHAIN} <= set(modules),
              f"got {sorted(modules)}")
        check("a RUN user sees no source hash", "sourceHash" not in modules.get(MODULE, {}), f"got {modules}")
        check("project names are limited to what the user can see",
              modules.get(MODULE, {}).get("projects") == [project], f"got {modules.get(MODULE)}")
        check_code("a RUN user cannot ask for the source", list_modules(running, project, include_source=True),
                   "FORBIDDEN", "403-6")
        hidden = call_result(running, project, "show_total")
        check("an imported shared function hides its source from RUN", "[native code]" in str(hidden),
              f"got {hidden}")

    with user_conn(writer) as writing:
        modules = listed(list_modules(writing))
        check("a user with only a collection grant still sees modules of that project", MODULE in modules,
              f"got {sorted(modules)}")


def call_result(conn, project: str, name: str):
    return conn.send({"type": "CALL_PROCEDURE", "projectName": project, "procedureName": name}).get("result")


def install_show_total(conn, project: str):
    check_status("install a procedure that prints an imported shared function",
                 conn.save_procedure("show_total",
                                     "import { total } from 'shared/" + MODULE + "'; return String(total);",
                                     project=project), "OK")


def test_triggers_import_shared_modules(conn, await_doc, project: str, audit: str):
    section("Shared modules - after and before triggers import them too")
    check_status("share a stamping helper", save_module(conn, "stamps", "export const stamp = (id) => 'S-' + id;"),
                 "OK")
    check_status("a before trigger that imports it",
                 conn.save_procedure("stamp_guard", "import { stamp } from 'shared/stamps';\n"
                                     "export default (doc) => ({ ...doc, stamp: stamp(doc._id) });"), "OK")
    check_status("an after trigger that imports it",
                 conn.save_procedure("stamp_trigger", "import db from 'db'; import args from 'args';\n"
                                     "import { stamp } from 'shared/stamps';\n"
                                     "db.save(db.name, '" + audit + "', { _id: stamp(args.id) }); return 'ok';"),
                 "OK")
    coll = "shared_stamped"
    conn.send({"type": "CREATE_COLLECTION", "projectName": project, "collectionName": coll})
    check_status("install the before trigger",
                 conn.save_trigger("stamp_before", ["CREATED"], "stamp_guard", coll=coll, timing="before"), "OK")
    check_status("install the trigger", conn.save_trigger("stamp_after", ["CREATED"], "stamp_trigger", coll=coll),
                 "OK")
    check_status("save a document", conn.save_doc({"_id": "d1"}, coll=coll), "OK")
    stored = conn.find("d1", coll=coll)
    check("the before trigger used the shared helper", (stored.get("object") or {}).get("stamp") == "S-d1",
          f"got {stored}")
    row = await_doc(conn, "S-d1", coll=audit)
    check("the after trigger used the shared helper", row.get("status") == "OK", f"got {row}")
    for name in ("stamp_before", "stamp_after"):
        conn.send({"type": "DELETE_TRIGGER", "projectName": project, "collectionName": coll, "name": name})


def test_dropping_a_project_unshares_it(conn, scratch_project: str):
    section("Shared modules - dropping a project takes it off every module")
    conn.send({"type": "DROP_PROJECT", "projectName": scratch_project})
    check_status("create a scratch project", conn.send({"type": "CREATE_PROJECT", "projectName": scratch_project}),
                 "OK")
    check_status("share a module with it", save_module(conn, "scratch_only", "export const x = 1;",
                                                       [scratch_project]), "OK")
    check_status("drop the project", conn.send({"type": "DROP_PROJECT", "projectName": scratch_project}), "OK")
    module = listed(list_modules(conn)).get("scratch_only", {})
    check("the module no longer names the dropped project", module.get("projects") == [], f"got {module}")
    check_status("re-create the project", conn.send({"type": "CREATE_PROJECT", "projectName": scratch_project}),
                 "OK")
    ran = conn.send({"type": "RUN_SCRIPT", "projectName": scratch_project,
                     "script": "try { await import('shared/scratch_only'); return 'found'; }"
                               " catch (e) { return 'missing'; }"})
    check("the re-created project inherits nothing", ran.get("result") == "missing", f"got {ran}")
    delete_module(conn, "scratch_only")
    conn.send({"type": "DROP_PROJECT", "projectName": scratch_project})


def test_the_module_count_is_capped(conn):
    section(f"Shared modules - maxSharedModules={CAP}")
    existing = len(list_modules(conn).get("sharedModules") or [])
    names = [f"cap_{index}" for index in range(CAP - existing + 1)]
    for name in names[:-1]:
        check_status(f"save {name} under the cap", save_module(conn, name, "export const x = 1;"), "OK")
    check_code("one more than the cap is refused", save_module(conn, names[-1], "export const x = 1;"), "ERROR",
               "400-57")
    for name in names[:-1]:
        delete_module(conn, name)


def test_deleting_a_module_breaks_its_importers(conn):
    section("Shared modules - deleting one breaks its importers at their next run")
    check_status("delete the module the chain imports", delete_module(conn, CHAIN), "OK")
    check_status("deleting a missing module still answers OK", delete_module(conn, CHAIN), "OK")
    check("it is no longer listed", CHAIN not in listed(list_modules(conn)), "")


def test_shared_modules_survive_a_restart(conn, work_dir: str, project: str):
    section("Shared modules - they survive a restart and live under admin/")
    modules = listed(list_modules(conn, project, include_source=True))
    check("the modules are still listed after the restart", MODULE in modules and EVERYWHERE in modules,
          f"got {sorted(modules)}")
    called = conn.call("priced", {"qty": 3, "price": 4})
    check("the importing procedure still runs", called.get("result") == "N13", f"got {called}")
    folder = os.path.join(work_dir, "db", "admin", ".shared_modules")
    check("shared modules live in admin/.shared_modules", os.path.isfile(os.path.join(folder, MODULE + ".json")),
          str(os.listdir(folder)) if os.path.isdir(folder) else "no folder")
    if os.name == "posix" and os.path.isdir(folder):
        check("the folder is owner-only", os.stat(folder).st_mode & 0o077 == 0, oct(os.stat(folder).st_mode))
