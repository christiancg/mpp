# MPP for VS Code

Connect VS Code to an [MPP](https://github.com/christiancg/mpp) server and work on its projects from your editor: browse
collections, documents, procedures, resources, triggers, schedules, entrypoints, middlewares, static mounts and project
files, pull a project into a directory, edit it with the normal editor, push it back when you save, and see the result
straight away by calling the procedure, sending a request to the entrypoint or opening the static mount in a browser.

It speaks the wire protocol of the server built from the same commit (it is built on the TypeScript client in
[`clients/typescript`](https://github.com/christiancg/mpp/blob/main/clients/typescript/README.md)). Each release's notes
name the lowest server release it works with (see
[compatibility](https://github.com/christiancg/mpp/blob/main/docs/compatibility.md#client-libraries)).

## Getting started

1. Open the **MPP** view in the activity bar and choose **Add Connection...** (or edit `mpp.connections` in the settings).
   The password is asked once and kept in VS Code's secret storage, never in the settings.
2. Expand the connection to browse its projects. Clicking an item opens the server's copy read-only. The connection's
   row shows the server's version, and its tooltip the server's state, protocol, uptime, HTTP port and, to an admin,
   the cluster; **Show Server Info** (the info icon on the connection, or the command palette) writes the same to the
   **MPP** output channel, with the server's totals of what you can see and, to an admin, its memory, cache, triggers,
   schedules, scripts, live streams and background work. **Show Project Stats** (on a project) writes the project's
   collections, indexes, pages, documents and size, its files and open live streams, and one line per collection with
   its document count, size and indexes.
3. Right-click a project and choose **Pull Project into Directory...** (or use the cloud icon on its row, or the command
   palette). The directory becomes a _mirror_ of the project and is added to the workspace.
4. Edit any file in the mirror and save: it is pushed to the server. Above a procedure, **Call...** runs it with the
   arguments you type; above an entrypoint, **Send Request...** calls it over HTTP; above a static mount, **Open in
   Browser** opens it.

## The mirror

A mirror holds one project of one connection:

| Path                                            | What it is                                                                                      |
| ----------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `procedures/<name>.js`                          | the procedure's source                                                                          |
| `shared/<name>.js`                              | a shared module the project can import (see [Shared modules](#shared-modules))                  |
| `resources/<name>.json`                         | a resource (`kind`, `description`, `enabled`; a config's `value`; a service's `options` if set) |
| `resources/<name>.js`                           | a service's source (see [Resources](#resources))                                                |
| `entrypoints/<name>.json`                       | an HTTP entrypoint (`method`, `path`, `procedureName`, `enabled`, `live`, ...)                  |
| `middlewares/<name>.json`                       | a middleware (`phase`, `order`, `match`, `procedureName`, ...)                                  |
| `mounts/<name>.json`                            | a static mount (`pathPrefix`, `directory`, `indexFile`, `fallbackFile`, `cacheControl`, ...)    |
| `schedules/<name>.json`                         | a schedule (`procedureName`, `cron` or `intervalMs`, `args`, ...)                               |
| `collections/<collection>/schema.json`          | the collection's JSON Schema                                                                    |
| `collections/<collection>/indexes.json`         | the collection's indexes, a sorted JSON array of field names such as `["email"]`                |
| `collections/<collection>/triggers/<name>.json` | a trigger (`procedureName`, `events`, `timing`, `mode`, ...)                                    |
| `files/...`                                     | the project's files, byte for byte                                                              |
| `data/<collection>/<id>.json`                   | a document, only the ones you chose **Edit in Mirror** for                                      |
| `tests/**/*.test.js`                            | test files, run from the Test Explorer and never pushed (see [Testing](#testing))               |
| `.mpp/state.json`                               | what was last synced (ignored by git)                                                           |

Definition files hold exactly the fields the definition takes, in a fixed order and starting with its `name`, so a
mirror can be committed to git and its diffs stay readable. What the server owns (`version`, `definer`, `url`, ...)
shows in the tree's hover instead. Entrypoints and middlewares always name their procedure with `procedureName`. A file
outside this layout, such as a `scratch/` directory of scripts, is never pushed.

The `procedureName` of a trigger, schedule, entrypoint or middleware is a link: Ctrl+click it (Cmd+click on macOS) or
press F12 to open the procedure. The mirror's copy opens when it has one, otherwise the server's, and a name that is in
neither is not a link. A definition opened from the **Servers** tree links the same way. In the tree, **Go to
Procedure** (the function icon on the row) opens the procedure of the definition it is on. A procedure that imports
another one (`procedures/<name>`) already jumps to it through the mirror's `jsconfig.json`.

Every definition file is checked against a JSON Schema as you type, in the mirror and when opened from the server:
Ctrl+Space completes field names and the values a field allows (a trigger's `events`, an entrypoint's `method`, a
middleware's `phase` and `match`, ...), hovering a field describes it, and an unknown field, a wrong type, a missing
required field or a value the server refuses is underlined before you push. This covers entrypoints, middlewares, static
mounts, schedules, triggers, resources and `indexes.json`; a collection's `schema.json` is checked against the JSON
Schema meta-schema. The extension associates the schemas with each mirror's directory in the user-level `json.schemas`
setting, so JSON files of other projects are left alone. The entries of a mirror whose directory was deleted go the next
time the extension starts. Fields that take values from a fixed list also get lenses: **Add event** above a trigger's
`events` picks one of the events not yet there, **Add method** and **Add target** do the same for a middleware's
`match`, and **Remove ...** on each entry takes it out. The edit stays unsaved, so saving pushes it as usual.

A mirror also gets a `jsconfig.json` (only when it has none) and the engine's type declarations in `.mpp/types/`, kept
in step with the extension. The editor then completes and checks everything a procedure can import or use: `db`, `args`,
`script`, `middleware`, `net`, `zlib`, `fs`, `path`, `buffer`, `events`, `util`, `url`, `querystring`, `crypto`,
`assert`, `assert/strict`, `test` (each also under its `node:` name), the `Buffer`, `Geo`, `Vector`, `DbDateTime` and
`DbTime` globals, and the web globals. What the engine refuses, such as `fs.watch` or `path.win32`, is left out, so it
is not offered. The generated `jsconfig.json` turns off automatic type acquisition
(`"typeAcquisition": { "enable": false }`, `"types": []`): otherwise VS Code downloads `@types/node` and merges Node's
`fs`, `crypto`, `zlib` and `net` into these modules, offering functions the engine does not have.

Type checking is on in that `jsconfig.json` (`"checkJs": true`), so a wrong argument or an unknown field is underlined
as you type. It isn't strict (`"strict": false`): plain JavaScript needs no annotations, and a value that may be `null`
is not reported. The errors only show in the editor, and pushing never depends on them. Set `"checkJs": false` to turn
them off, or put `// @ts-nocheck` on the first line of one file. A mirror that already has a `jsconfig.json` keeps it as
it is: add the two options to it, or delete it and reload the window.

TypeScript reports a top-level `return` as an error, although that is how a procedure returns its value. The extension
includes a TypeScript server plugin that removes that error in mirrors and checks the returned expression.

`args` is typed by what calls the procedure, read from the mirror's definition files:

| The procedure is the `procedureName` of         | `args` is                                                                                                        |
| ----------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| an entrypoint                                   | `EntrypointArgs`: `path`, `pathParams`, `query`, `headers`, `body`, `remoteAddress`, ...                         |
| a middleware                                    | `MiddlewareArgs`: the request plus `middleware`, `target`, `locals` and, on egress, `response`                   |
| an after trigger                                | `TriggerArgs`: `event`, `collection`, `id`, `document`, `actingUser`, ...                                        |
| a schedule                                      | the shape of that schedule's own `args`                                                                          |
| several of these                                | all of their fields together, and any other field too                                                            |
| nothing (a before trigger's procedure included) | every field of the three shapes, and any other field too, since `CALL_PROCEDURE` and `RUN_SCRIPT` pass their own |

The plugin resolves `import args from "args"` in `procedures/<name>.js` to `.mpp/types/args/<name>.d.ts`, which the
extension rewrites whenever a procedure or a definition file changes, so saving an entrypoint updates the hints of its
procedure. The shapes are also named types: `/** @type {args.TriggerArgs} */`.

`resources.get` completes the names of the mirror's enabled resources and types what each one answers, read from
`resources/<name>.json` and a service's `resources/<name>.js`:

| The resource is   | `resources.get(name)` is                                                                           |
| ----------------- | -------------------------------------------------------------------------------------------------- |
| a config          | its `value`'s shape, read-only at every level                                                      |
| a secret          | `string`, as the server answers every secret                                                       |
| a service         | its exported functions but `start` and `stop`, each returning a promise (`instantiate` keeps both) |
| not in the mirror | `string`, since that is usually a secret set from another client; in `tests/` and `shared/`, `any` |

A name missing from the mirror is not a type error. Instead, while a connection to the mirror's server is open, the
extension checks each `resources.get("name")` and `resources.instantiate("name")` in a procedure or a service
against `LIST_RESOURCES`, names only, never values:

- on the server but not in the mirror: a hint, with a **Pull** quick fix that brings it in and types it;
- missing, disabled, or not a service for `instantiate`: a warning, since the call throws when the script runs.

It follows `import resources from "resources"`, `import * as r` and `import { get as read }`, and asks the server
again after a save or a pull. With no open connection it never asks for a password: the checks wait until the next
command connects. The plugin resolves
`import resources from "resources"` to `.mpp/types/resources/strict.d.ts`, or `lenient.d.ts` in `tests/` (a
`t.mock.resource` double can answer any value) and `shared/` (a shared module reads the resources of whichever project
imports it), and the extension rewrites both whenever a resource's file changes.

### Creating from the tree

Every group in the **Servers** tree has a `+` on its row and a **New ...** entry at the top of its right-click
menu: **New Collection...**, **New Procedure...**, **New Shared Module...**, **New Resource...**, **New Entrypoint...**,
**New Middleware...**, **New Static Mount...** and **New Schedule...**, and **New Trigger...** on a collection's
**Triggers**. A definition is written as a template into the mirror of the project you right-clicked, even when
another mirror is open, and opened: saving it pushes it. A project with no mirror offers **Pull Project into
Directory...** first. **New Resource...** asks for the kind: a config or a service is written to the mirror (a service
as its `.json` and its `.js`), and a secret goes to **Set Secret Value...**. A name already in the mirror opens that
file instead. A collection is created on the server straight away.

**Files** and every directory under it have **Upload Files...** (the upload icon), **New File...** and **New
Directory...**. Uploads and directories go to the server directly, and the uploaded files are then pulled into the
mirror if there is one; uploading over a name already in the directory asks whether to replace it. **New File...**
creates an empty file under the mirror's `files/`, which is pushed when it is written. **Rename or Move...** (or F2) on
a file or directory asks for its new path, with the name selected, moves it on the server (creating the directories it
needs) and pulls both places into the mirror; moving onto an existing file asks whether to replace it.

A collection's **Documents** has **New Document...**, which asks for the `_id`, writes `{"_id": ...}` to
`data/<collection>/<id>.json` in the mirror and opens it; saving pushes it. An `_id` the server already holds opens
that document instead. **Import Documents...** and **Export Documents...** are on **Documents** and on the collection:
see [Browsing documents](#browsing-documents).

### Indexes

Each collection lists its **Indexes**, each with its kind (`unique`, `compound`, `text`). **New Index...** (the `+`)
asks for the kind and the fields: one field for an index or a text index, 2 to 4 for a compound index (used by an
`AND` of `EQUALS` on all of them), 1 to 4 for a unique one. It is created on the server, so a unique index over a
collection that already has duplicates is refused with the server's `409-26` at once. **Drop Index** asks first.
Either way, the mirror's `collections/<collection>/indexes.json` is pulled afterwards, so it stays in step and a later
push never drops the new index. **Reindex...** is on **Indexes** too.

### Push, pull and conflicts

- **Push on save** (`mpp.pushOnSave`, on by default) pushes the saved item only. **MPP: Push** pushes every local
  change. **Push This File** and **Compare with Server**, in the Explorer's menu of a mirrored file, act on that file.
- Every push says which version it last saw (`ifVersion`). If someone changed the item on the server since, nothing is
  overwritten: you get **Compare**, **Overwrite Server** or **Take Server Version**.
- Schemas, indexes and documents have no version on the server, so for them the extension reads the server's copy right
  before it writes and compares it with the one it last synced. A change landing between that read and the write can
  still be overwritten.
- A procedure the server cannot parse is refused, nothing is stored, and the error shows at its line in the editor.
- A value that a unique index already holds, a route or path prefix another item serves, and a name that differs from
  another only by case are refused the same way, with the server's reason.
- Deleting a file locally never deletes it on the server when you save. **MPP: Push** lists what would be deleted and
  asks first; **Delete on Server** in the tree deletes one item.
- The same goes for indexes. Saving `indexes.json` creates the fields it adds and never drops one: a field removed from
  the file stays indexed, and the file shows as a local change. **MPP: Push** lists each drop as
  `drop index <field> on <collection>` among the deletions it asks about, and deleting the file drops every index of the
  collection behind the same question. A collection without indexes has no `indexes.json`. Fields joined with commas are
  one compound index, and a unique index is written as an object: `{"field": "tenantId,email", "unique": true}`.
  Saving can make a plain index unique; making a unique one plain drops and recreates it, so it waits for **MPP: Push**.
- **MPP: Pull** takes the server's changes. Items changed on both sides are left alone and reported as conflicts.
- Pushes go in dependency order: shared modules first, a library before the procedures that import it, procedures
  before the resources (a service may import a procedure), and a procedure before the triggers, schedules, entrypoints
  and middlewares that run it. A collection's indexes go before its triggers. Deletes go in the reverse order.
- An item that can't be pushed is refused with its file name and the reason, and the rest is pushed.
- A push first creates every collection that its schemas, indexes, triggers and documents name and the project doesn't
  have yet, so a mirror committed to git deploys into an empty project. If a collection can't be created, for example
  because the user may only read, that collection's items are refused with the reason and the rest is pushed.
- On macOS and Windows, server files whose paths differ only by case are not pulled, and the pull names them.

The **Source Control** view shows each mirror's conflicts, local changes and incoming server changes, the editor's
gutter shows changes against the server, and the Explorer badges changed files. Mirrors check the server every
`mpp.remotePollIntervalMs` (milliseconds, 30000 by default, `0` turns it off).

### Shared modules

A shared module is a SimpleJS module an admin saves once on the server, with `SAVE_SHARED_MODULE`, and shares with some
projects or with every one; their scripts import it as `shared/<name>`, the way they import `procedures/<name>`.

- The tree lists the ones shared with each project under **Shared modules**, right after **Procedures**. The hover shows
  the description, version, who last saved it and which projects it is shared with; a disabled one says so. Clicking one
  opens the server's copy read-only. Reading the source needs script `MANAGE` on the project (or an admin); without it
  clicking one shows a notification saying the source is hidden, and no editor opens.
- **MPP: Pull** writes every module shared with the project to `shared/<name>.js` and removes the ones that were
  deleted or are no longer shared. For anyone but an admin the files are read-only and the server owns them: a pull
  always overwrites the local copy, so they are never a conflict. For an admin they are writable and a pull leaves an
  unpushed local edit alone.
- The generated `jsconfig.json` maps `shared/*` onto that directory, so an `import { connect } from "shared/postgres"`
  type-checks, completes the module's exports and goes to their definition. While debugging, a frame in a shared module
  opens the mirrored file when it matches the server's copy.
- An admin pushes them like any other item: a save keeps the module's description, enabled flag and the projects it is
  shared with, a new file is shared with the mirror's project only, and deleting one is listed by **MPP: Push** with the
  other deletions. **New Shared Module...** asks for the name and whether only this project or every project may import
  it, saves it on the server and opens it. For anyone else a local change under `shared/` is reported as refused:
  shared modules are saved by an admin.

### Resources

A resource is a named object every script of the project reads with `import resources from "resources"`: a `CONFIG`
(any JSON value), a `SECRET` (sealed on the server, never returned) or a `SERVICE` (a long-running module other scripts
call).

- The tree lists them under **Resources**. A config opens its `resources/<name>.json`, a service its source. A service
  shows the state of its instance on the connected node (`STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`, and
  its pending calls); the hover adds its exports, its definer and its last error. A secret shows a lock and never
  opens.
- **New Resource...** (the `+` on **Resources**) creates a config, a service or a secret (see
  [Creating from the tree](#creating-from-the-tree)).
- **Set Secret Value...** (on a secret, or on **Resources** to create one) asks for the value in a password box and
  saves it straight to the server. A secret's value is never written to the mirror, the state file or the output.
- **MPP: Pull** writes `resources/<name>.json` for every resource and `resources/<name>.js` for every service. Both
  files are synced on their own: each pushes only its part (the `.json` keeps the server's source, the `.js` keeps the
  server's definition), so editing one never overwrites a server change to the other.
- Whether a `.js` belongs to a service is decided by its `.json`: a `.js` next to a config or a secret is refused on
  push. A new service needs both files; whichever is pushed first creates it from the two, and the other is then in
  sync. A new config needs only its `.json`.
- A secret's `.json` pushes only `description` and `enabled`, and the server keeps the sealed value. A `value` in it is
  refused, and so is a new secret written in the mirror: create it with **Set Secret Value...**.
- Deleting a resource is deleting its `.json`; deleting only a service's `.js` is refused. Resources are pushed after
  procedures, since a service may import a procedure and its imports are checked when it is saved, while scripts only
  read resources at run time; they are deleted before them.
- The generated `jsconfig.json` includes `resources/*.js`, so a service's source type-checks and completes like a
  procedure.
- Reading values and sources needs script `MANAGE` on the project. Without it, a config's value and a service's source
  open as a placeholder, and resources are left out of the mirror.

## Projects and quotas

- **New Project...** (the folder icon on a connection, or the command palette) asks for the name, then whether to keep
  the server's default quotas or set some now: pick the quotas to set and type a limit for each. Creating a project
  needs admin or the `CREATE_PROJECT` permission, and the creator becomes its first owner.
- To an admin and the project's owners, each project shows **Quotas**: every
  [project quota](https://github.com/christiancg/mpp/blob/main/docs/protocol.md#set_project_quotas) with what the project
  uses and its limit (`3 of 16`), and `override` when the project has its own value instead of the server default. The
  runtime quotas (scripts, live streams, services) count what runs on the node the connection reached.
- **Set Quota...** (the pencil on a quota) changes the limit; **Reset Quota to Server Default** (on an overridden one)
  removes the override. Byte quotas take a unit (`512MiB`, `2GiB`), and where `0` means unlimited the prompt says so. An
  owner may go up to the server default; only an admin goes above it, and the server's refusal is shown as an error.
  Lowering a quota below what the project uses deletes nothing: only new creations, writes and starts are refused.

- **Drop Project...** (on a project) and **Drop Collection...** (on a collection) ask you to type the name before
  anything is deleted. A dropped project's mirror is left on disk; after a collection drop the project's mirror is
  pulled.
- **Reindex...** (on a collection) rebuilds all its indexes, one indexed field, or the primary key, and prints what was
  rebuilt in the output.

## Users and permissions

An admin sees a **Users** node under each connection, listing every user with `admin` and the projects they own.

- **New User...** (on **Users**) asks for the name, the password twice and whether it is a user or an
  admin. A new user has no permissions until you give them some.
- **Edit Permissions** (clicking a user) opens their permissions as one JSON document, the shape `CHANGE_PERMISSIONS`
  takes: `admin`, `globalPermissions` (`CREATE_PROJECT`, `DROP_PROJECT`), `projectPermissions` and
  `scriptPermissions` keyed by project, and `collectionPermissions` keyed `project|collection`. Saving it replaces all of the user's permissions; an unknown key or value
  is refused with the allowed ones listed, and so is demoting the last admin. The document completes and checks those
  keys and values as you type, and lenses edit it: **Add global permission** picks one the user lacks, **Add project
  grant** and **Add script grant** pick a project from the server that has none yet and then the level, **Add collection
  grant** picks a project, then one of its collections, then the level, and **Remove ...** on each entry takes it out.
  Nothing changes on the server until you save.
- **Set Password...** and **Delete User** (on a user) ask for the password twice, or confirm first.
- **Set Owners...** (on a project) picks the project's owners from the users, the current ones preselected.
- **Change My Password...** (on a connection) asks for the current password and the new one twice, and replaces the
  password the extension keeps for that connection.

## Browsing documents

**Browse Documents** (the table icon on a collection or its **Documents**, or the command palette) opens a panel per
collection with a table of its documents. It reads them with `AGGREGATE`, so `READ` on the collection is enough.

- The filter form takes conditions of a field, an operator (`=`, `!=`, `>`, `>=`, `<`, `<=`, `in`, `not in`,
  `contains`, `regex`, `text`) and a value, matching all or any of them, plus a sort field and order and a page size
  (default `mpp.documentPageSize`). A value is read as JSON when it parses, so `5` is a number, `"5"` a string, `null`
  matches a missing field and `#geo(1,2)` a custom value; anything else is plain text. `in` and `not in` take
  comma-separated values or a JSON array. Enter in a value box runs the query.
- The status line shows how many documents match, which rows are on screen and how long it took; **Previous** and
  **Next** page through them. **JSON** switches the table to the documents' JSON. The form is remembered per
  collection.
- Each row has **Open** (the server's copy, read-only), **Edit** (into the project's mirror, as **Edit in Mirror**) and
  **Delete** (after confirming).
- **Delete Matching** and **Update Matching** (with a JSON object of the fields to set) act on every document the
  conditions match, not only the page. Both refuse to run without a condition and confirm with the count first.
- The **Pipeline** tab runs raw `AGGREGATE` steps (a JSON array) and shows the rows. It sends them as written, so
  `READ` on the collection is enough here too.
- **Explain**, in both tabs, runs the query with `"analyze": true` and shows the server's analysis under the table:
  whether an index was used and which, how many documents were scanned, the locks taken and the server's suggestions.
- **New Document** runs [New Document...](#creating-from-the-tree) for the collection. **Export** writes every document
  the conditions match, in the chosen sort (by `_id` when none), to a JSON Lines file (`.jsonl`), one document per line,
  or a `.json` array, by the name you give it. **Import Documents...** (on the collection or its **Documents**) reads a
  JSON array or a JSON Lines file (`.jsonl` or `.ndjson`), checks every line before sending anything (a bad line is
  named), confirms the count, then saves in batches of 500: a document whose `_id` exists is replaced. If the server
  refuses a batch, the import stops and says how many batches landed.
- **Live** follows the conditions with `LISTEN`: when another client changes a matching document, the page is read
  again and the status line says `updated live`. Switching to the Pipeline tab, or closing the panel, turns it off;
  if the server ends the subscription the box unchecks with the reason.

## Seeing what happens

- **Call...** above a procedure, or **Call Procedure...** on one in the tree, runs it with JSON arguments and prints the value, the logs
  and the run id in the **MPP** output channel.
- **Send Request...** (above an entrypoint) asks for the path parameters and, for `POST`, `PUT`, `PATCH` and `QUERY`, a
  JSON body, then shows the status and headers in the output and the body in a read-only editor. It uses the HTTP port
  the server reports, so the server needs `httpPort` set.
- **Run as Script** runs the active editor's text, or its selection, as an ad-hoc script in the mirror's project.
- **Run as Query** runs a JSON file of the form `{"collection": "orders", "pipeline": [ ... ]}` (the `AGGREGATE` steps,
  sent as written) and shows the rows; it needs `READ` on the collection. Without `pipeline` it returns every document,
  and any other key is refused. **Explain Query** runs it with `"analyze": true` and shows the server's analysis and
  the rows.
- **Test...** (above a trigger in the mirror) runs the server's trigger with `TEST_TRIGGER` for an event you pick and a
  sample document, and shows its decision, the document it would save and its logs, without writing anything.
- A live entrypoint (saved with `"live": true`, it answers with server-sent events) shows `live` in the tree. To a user
  who may manage the project's scripts (an admin, an owner or script `MANAGE`) it also shows how many streams are open
  on it, and offers **Close Live Streams** on it and **Close All Live Streams** on **Entrypoints**. Both ask first, end
  the streams with an `end` event and say how many were closed.
- **Show Project Activity** (on a project in the tree) follows the project's run history (`script_runs`) live. Admins
  also see the scripts running now, with **Cancel Script Run**, the dead-lettered trigger runs, with **Replay Trigger Run** and
  **Discard Trigger Run**, and, when there are any, the cluster's in-doubt distributed transactions, with **Commit Transaction** and
  **Abort Transaction**. A list the server can't read shows its error in its own section, and an action that found
  nothing to act on (a run that is already resolved, or on a node that can't be reached) says so.

## Debugging

The extension is a debugger for the project's SimpleJS scripts. Set breakpoints in a mirror's `procedures/<name>.js`
files and start one of two configurations of type `mpp`:

- **Attach** stops every run of the project's scripts that runs as your user (any run, for a project owner or an admin):
  procedures called by any client, entrypoints, middlewares, triggers, schedules and the procedures
  they import. **Attach Debugger** on a project in the tree starts one.
- **Launch** attaches, applies the breakpoints, calls one procedure with the arguments you give and prints its result in
  the Debug Console; the session ends when the call returns. **Debug Procedure...** in a procedure's editor title or
  context menu asks for the arguments and starts one.

While a run is paused you get its call stack, its scopes and variables, hover values, watches and the Debug Console,
and you can continue, step over, into and out. A stack frame in a procedure whose server source equals the local file
opens that file; any other frame, such as an imported procedure you changed locally, opens the server's source
read-only. A breakpoint stays unverified, with _the local file differs from the server's version; push it first_, until
the file you set it in matches the server, since the lines would not line up. Conditional breakpoints, hit counts and
logpoints work, and the **Thrown errors** exception breakpoint pauses a run where it throws. A paused trigger or
before trigger holds its collection's locks, and the Debug Console says so.

`connection`, `project` and `root` (the mirror directory) default to the workspace mirror, so a `launch.json` can be as
short as this:

```json
{
    "version": "0.2.0",
    "configurations": [
        { "type": "mpp", "request": "attach", "name": "Attach to the shop" },
        {
            "type": "mpp",
            "request": "attach",
            "name": "Debug the HTTP API",
            "connection": "local",
            "project": "shop",
            "kinds": ["ENTRYPOINT", "MIDDLEWARE"],
            "pauseOnThrow": true
        },
        {
            "type": "mpp",
            "request": "launch",
            "name": "Debug getOrder",
            "procedureName": "getOrder",
            "args": { "pathParams": { "id": "o-1" } }
        }
    ]
}
```

`kinds` limits which runs stop (`RUN_SCRIPT`, `CALL_PROCEDURE`, `TRIGGER`, `SCHEDULE`, `BEFORE_TRIGGER`, `ENTRYPOINT`,
`MIDDLEWARE`; all of them when omitted). The server must have `scriptDebugEnabled` on (the default), and it releases a
run that stays paused longer than `scriptDebugMaxPauseMs`.

A launch can run a test file instead of a procedure: give `testFile` (its path in the mirror) and, optionally,
`testNamePatterns`. F5 in an open test file does the same, and so does the Test Explorer's **Debug** profile (see
[Testing](#testing)). Such a launch stops only `RUN_SCRIPT` runs unless `kinds` says otherwise, prints the test report
in the Debug Console and ends when the file has run.

```json
{ "type": "mpp", "request": "launch", "name": "Debug the pricing tests", "testFile": "tests/pricing.test.js" }
```

Breakpoints in a file under `tests/` are set by the file's saved content: the server keys them by the source's hash,
so a run of exactly that text stops at them, and its frames open the local file. Save a test file before you debug
it; an edited, unsaved file no longer matches. Two test files with identical content share their breakpoints.

## Testing

Tests live in the mirror's `tests/` directory, as `tests/**/*.test.js` files written with the engine's `test` and
`assert` modules (Node's `node:test` and `node:assert` API):

```js
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { quote } from "procedures/pricing";

describe("pricing", () => {
    it("asks the rates service", async (t) => {
        t.mock.fetch(() => Response.json({ rate: 0.9 }));
        assert.equal(await quote(100), 90);
    });
});
```

- The **Testing** view lists each mirror's test files and the suites and tests it finds in them; a test whose name is
  built at run time, such as one in a loop, appears once the file has run. The editor completes and checks the test
  files like the procedures, `test`, `assert` and the `mock.fetch`/`mock.net` doubles included.
- **Run** sends each file as a `RUN_SCRIPT` to the mirror's own connection and project, one file at a time, and shows
  every test's result: a failed assertion opens a diff of the expected and actual values at the failing line, each
  test's console lines are attached to it, and the file's whole output follows. Running a suite or a single test sends
  only its name (`testNamePatterns`). A file that does not parse, throws at its top level or times out marks its tests
  as errored with the server's message.
- The tests run against what is on the server, never against an emulator. Before a mirror's first file, pending
  push-on-save writes are sent and awaited; if the mirror still has local changes that are not pushed, the run's output
  says the tests ran against the server's copy.
- `tests/` is never pushed: test files are only sent to be run.
- **Debug** saves the file and runs it under the debugger (see [Debugging](#debugging)): breakpoints in the test file
  and in the procedures it imports pause, and the results land in the Testing view exactly as with **Run**.
- Tests run against the project's real data, with no implicit rollback. Use a development server or a project of your
  own, and seed and clean up in `before`/`after` hooks. `mock.fetch` and `mock.net` answer at the platform level, so a
  test never reaches a real outside service.

## Settings

| Setting                    | Default |                                                                                                                      |
| -------------------------- | ------- | -------------------------------------------------------------------------------------------------------------------- |
| `mpp.connections`          | `[]`    | `name`, `host`, `port` (8989), `username`, `tls`, `caFile` (PEM, relative to the first workspace folder), `insecure` |
| `mpp.pushOnSave`           | `true`  | push a mirrored item when it is saved                                                                                |
| `mpp.documentPageSize`     | `50`    | documents a collection shows at a time                                                                               |
| `mpp.remotePollIntervalMs` | `30000` | milliseconds between checks of the server for changes; `0` turns it off                                              |
| `mpp.requestTimeoutMs`     | `60000` | how long a request to the server may take                                                                            |

`insecure: true` skips certificate verification; use it only against a development server.

## Building and testing

```bash
npm ci
npm run verify                       # Prettier, ESLint, tsc, unit tests with coverage, build
npm run package                      # dist/mpp-vscode.vsix
MPP_JAR=$PWD/../../target/mpp.jar npm run test:it      # against a real server (mvn -DskipTests package first)
npm run test:vscode                  # the extension inside VS Code (xvfb-run on Linux)
```
