# MPP for VS Code

Connect VS Code to an [MPP](https://github.com/christiancg/mpp) server and work on its projects from your editor: browse
collections, documents, procedures, triggers, schedules, entrypoints, middlewares, static mounts and project files, pull
a project into a folder, edit it with the normal editor, push it back when you save, and see the result straight away by
calling the procedure, sending a request to the entrypoint or opening the mount in a browser.

It speaks the wire protocol of the server built from the same commit (it is built on the TypeScript client in
[`clients/typescript`](https://github.com/christiancg/mpp/blob/main/clients/typescript/README.md)). Each release's notes name the lowest server release it works with (see
[compatibility](https://github.com/christiancg/mpp/blob/main/docs/compatibility.md#client-libraries)).

## Getting started

1. Open the **MPP** view in the activity bar and choose **Add Connection** (or edit `mpp.connections` in the settings).
   The password is asked once and kept in VS Code's secret storage, never in the settings.
2. Expand the connection to browse its projects. Clicking an item opens the server's copy read-only.
3. Right-click a project and choose **Pull Project into Folder...** (or use the cloud icon on its row, or the command
   palette). The folder becomes a _mirror_ of the project and is added to the workspace.
4. Edit any file in the mirror and save: it is pushed to the server. Above a procedure, **Call** runs it with the
   arguments you type; above an entrypoint, **Send Request** calls it over HTTP; above a static mount, **Open in
   Browser** opens it.

## The mirror

A mirror holds one project of one connection:

| Path                                            | What it is                                                                                    |
| ----------------------------------------------- | --------------------------------------------------------------------------------------------- |
| `procedures/<name>.js`                          | the procedure's source                                                                        |
| `shared/<name>.js`                              | a shared module the project can import, read-only (see [Shared modules](#shared-modules))     |
| `entrypoints/<name>.json`                       | an HTTP entrypoint (`method`, `path`, `procedureName`, `timeoutMs`, `description`, `enabled`) |
| `middlewares/<name>.json`                       | a middleware (`phase`, `order`, `match`, `procedureName`, ...)                                |
| `mounts/<name>.json`                            | a static mount (`pathPrefix`, `folder`, `indexFile`, `fallbackFile`, `cacheControl`, ...)     |
| `schedules/<name>.json`                         | a schedule (`procedureName`, `cron` or `intervalMs`, `args`, ...)                             |
| `collections/<collection>/schema.json`          | the collection's JSON Schema                                                                  |
| `collections/<collection>/triggers/<name>.json` | a trigger (`procedureName`, `events`, `timing`, `mode`, ...)                                  |
| `files/...`                                     | the project's files, byte for byte                                                            |
| `data/<collection>/<id>.json`                   | a document, only the ones you chose **Edit in Mirror** for                                    |
| `.mpp/state.json`                               | what was last synced (ignored by git)                                                         |

Definition files hold exactly the fields the definition takes, in a fixed order, so a mirror can be committed to git
and its diffs stay readable. What the server owns (`version`, `definer`, `url`, ...) shows in the tree's hover instead.
Entrypoints and middlewares always name their procedure with `procedureName`. A file outside this layout, such as a
`scratch/` folder of scripts, is never pushed.

A mirror also gets a `jsconfig.json` (only when it has none) and the engine's type declarations in `.mpp/types/`, kept
in step with the extension. The editor then completes and checks everything a procedure can import or use: `db`,
`args`, `script`, `middleware`, `net`, `zlib`, `fs`, `path`, `buffer`, `events`, `util`, `url`, `querystring`,
`crypto` (each also under its `node:` name), the `Buffer`, `Geo`, `Vector`, `DbDateTime` and `DbTime` globals, and
the web globals. What the engine refuses, such as `fs.watch` or `path.win32`, is left out, so it is not offered. The
generated `jsconfig.json` turns off automatic type acquisition (`"typeAcquisition": { "enable": false }`, `"types": []`):
otherwise VS Code downloads `@types/node` and merges Node's `fs`, `crypto`, `zlib` and `net` into these modules,
offering functions the engine does not have.

### Push, pull and conflicts

- **Push on save** (`mpp.pushOnSave`, on by default) pushes the saved item only. **MPP: Push** pushes every local change.
- Every push says which version it last saw (`ifVersion`). If someone changed the item on the server since, nothing is
  overwritten: you get **Compare**, **Overwrite Server** or **Take Server Version**.
- Schemas and documents have no version on the server, so for them the extension reads the server's copy right before it
  writes and compares it with the one it last synced. A change landing between that read and the write can still be
  overwritten.
- A procedure the server cannot parse is refused, nothing is stored, and the error shows at its line in the editor.
- Deleting a file locally never deletes it on the server when you save. **MPP: Push** lists what would be deleted and
  asks first; **Delete on Server** in the tree deletes one item.
- **MPP: Pull** takes the server's changes. Items changed on both sides are left alone and reported as conflicts.
- Pushes go in dependency order: a library before the procedures that import it, a procedure before the triggers,
  schedules, entrypoints and middlewares that run it. Deletes go in the reverse order.
- On macOS and Windows, server files whose paths differ only by case are not pulled, and the pull names them.

The **Source Control** view shows each mirror's conflicts, local changes and incoming server changes, the editor's gutter
shows changes against the server, and the Explorer badges changed files. Mirrors check the server every
`mpp.remotePollSeconds` (30 by default, `0` turns it off).

### Shared modules

A shared module is a SimpleJS module an admin saves once on the server, with `SAVE_SHARED_MODULE`, and shares with some
projects or with every one; their scripts import it as `shared/<name>`, the way they import `procedures/<name>`.

- The tree lists the ones shared with each project under **Shared modules**, right after **Procedures**. The hover shows
  the description, version, who last saved it and which projects it is shared with; a disabled one says so. Clicking one
  opens the server's copy read-only. Reading the source needs script `MANAGE` on the project (or an admin); without it
  clicking one shows a notification saying the source is hidden, and no editor opens.
- **MPP: Pull** writes every module shared with the project to `shared/<name>.js`, read-only, and removes the ones that
  were deleted or are no longer shared. The server owns them: a pull always overwrites the local copy, so they are
  never a conflict.
- The generated `jsconfig.json` maps `shared/*` onto that folder, so an `import { connect } from "shared/postgres"`
  type-checks, completes the module's exports and goes to their definition. While debugging, a frame in a shared module
  opens the mirrored file when it matches the server's copy.
- They are never pushed. A local change under `shared/` is reported as refused: shared modules are saved by an admin,
  for example with `client.sharedModules.save(...)` from the TypeScript client.

## Seeing what happens

- **Call** (above a procedure, or on a procedure in the tree) runs it with JSON arguments and prints the value, the logs
  and the run id in the **MPP** output channel.
- **Send Request** (above an entrypoint) asks for the path parameters and, for `POST`, `PUT`, `PATCH` and `QUERY`, a JSON
  body, then shows the status and headers in the output and the body in a read-only editor. It uses the HTTP port the
  server reports, so the server needs `httpPort` set.
- **Run as Script** runs the active editor's text, or its selection, as an ad-hoc script in the mirror's project.
- **Run as Query** runs a JSON file of the form `{"collection": "orders", "pipeline": [ ... ]}` (the `AGGREGATE` steps)
  and shows the rows. It runs as a script, so it needs script `RUN` on the project.
- **Show Activity of Project** (on a project in the tree) follows the project's run history (`script_runs`) live. Admins
  also see the scripts running now, with **Cancel Script**, and the dead trigger runs, with **Retry** and **Discard**.

## Debugging

The extension is a debugger for the project's SimpleJS scripts. Set breakpoints in a mirror's `procedures/<name>.js`
files and start one of two configurations of type `mpp`:

- **Attach** stops every run of the project's scripts that runs as your user (any run, for a project owner or an admin):
  procedures called by any client, entrypoints, middlewares, triggers, before-write hooks, schedules and the procedures
  they import. **Attach Debugger** on a project in the tree starts one.
- **Launch** attaches, applies the breakpoints, calls one procedure with the arguments you give and prints its result in
  the Debug Console; the session ends when the call returns. **Debug Procedure** in a procedure's editor title or
  context menu asks for the arguments and starts one.

While a run is paused you get its call stack, its scopes and variables, hover values, watches and the Debug Console,
and you can continue, step over, into and out. A stack frame in a procedure whose server source equals the local file
opens that file; any other frame, such as an imported procedure you changed locally, opens the server's source
read-only. A breakpoint stays unverified, with _the local file differs from the server's version; push it first_, until
the file you set it in matches the server, since the lines would not line up. Conditional breakpoints, hit counts and
logpoints work, and the **Thrown errors** exception breakpoint pauses a run where it throws. A paused trigger or
before-write hook holds its collection's locks, and the Debug Console says so.

`connection`, `project` and `root` (the mirror folder) default to the workspace mirror, so a `launch.json` can be as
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
            "procedure": "getOrder",
            "args": { "pathParams": { "id": "o-1" } }
        }
    ]
}
```

`kinds` limits which runs stop (`RUN_SCRIPT`, `CALL_PROCEDURE`, `TRIGGER`, `SCHEDULE`, `BEFORE_HOOK`, `ENTRYPOINT`,
`MIDDLEWARE`; all of them when omitted). The server must have `scriptDebugEnabled` on (the default), and it releases a
run that stays paused longer than `scriptDebugMaxPauseMs`.

## Settings

| Setting                 | Default |                                                                                                                      |
| ----------------------- | ------- | -------------------------------------------------------------------------------------------------------------------- |
| `mpp.connections`       | `[]`    | `name`, `host`, `port` (8989), `username`, `tls`, `caFile` (PEM, relative to the first workspace folder), `insecure` |
| `mpp.pushOnSave`        | `true`  | push a mirrored item when it is saved                                                                                |
| `mpp.documentPageSize`  | `50`    | documents a collection shows at a time                                                                               |
| `mpp.remotePollSeconds` | `30`    | how often mirrors check the server for changes; `0` turns it off                                                     |
| `mpp.requestTimeoutMs`  | `60000` | how long a request to the server may take                                                                            |

`insecure: true` skips certificate verification; use it only against a development server.

## Building and testing

```bash
npm ci
npm run verify                       # Prettier, ESLint, tsc, unit tests with coverage, build
npm run package                      # dist/mpp-vscode.vsix
MPP_JAR=$PWD/../../target/mpp.jar npm run test:it      # against a real server (mvn -DskipTests package first)
npm run test:vscode                  # the extension inside VS Code (xvfb-run on Linux)
```
