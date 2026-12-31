# Connecting an AI assistant (MCP)

The server jar is also a [Model Context Protocol](https://modelcontextprotocol.io) server. Started with `--mcp`, it
speaks MCP over its standard input and output, so Claude Code, Claude Desktop, the Claude Agent SDK and any other MCP
host that starts local servers can create and run projects on an existing MPP instance: collections, documents,
queries, schemas, indexes, procedures, triggers, schedules, HTTP entrypoints, middlewares, static mounts and
project files.

- [What it is](#what-it-is)
- [Before you start](#before-you-start)
- [Choose the user it acts as](#choose-the-user-it-acts-as)
- [Claude Code](#claude-code)
- [Claude Desktop](#claude-desktop)
- [Other MCP hosts](#other-mcp-hosts)
- [Without a local Java: Docker](#without-a-local-java-docker)
- [Connection options](#connection-options)
- [What you can do](#what-you-can-do)
- [Limits](#limits)
- [Troubleshooting](#troubleshooting)

## What it is

The assistant starts `java -jar mpp.jar --mcp ...` as a child process. That process logs in to the server's client port
once, as the user you configure, and every tool the assistant calls becomes one ordinary request on that connection.
The server checks that user's grants on every call exactly as it does for any other client, so the assistant can do
what that user can do and nothing more: a refused call comes back to the assistant as a `FORBIDDEN` result with its
error code. Admin-only tools are left out of the tool list for a non-admin, but that only keeps the list short; calling
one anyway is still refused by the server.

It works with any host that runs a local (stdio) MCP server: Claude Code, Claude Desktop, the Agent SDK, and editors
such as VS Code and Cursor. It does not work with claude.ai on the web or mobile, or with the Claude API's MCP
connector: those only reach remote MCP servers at a URL, and this one runs beside the assistant.

## Before you start

- Java 27 or newer on the machine that runs the assistant, or Docker (see
  [Without a local Java](#without-a-local-java-docker)).
- `mpp.jar`, from a release or built with `mvn clean package -DskipTests` (it lands in `target/mpp.jar`).
- The server's client port (8989 by default) reachable from that machine. Use [TLS](#tls) when it crosses a network.
- An MPP user for the assistant.

## Choose the user it acts as

Give the assistant its own user with only the grants it needs, rather than the admin (see the
[permission model](protocol.md#permission-model)). Three common profiles, created by an admin with
[`CREATE_USER`](protocol.md#create_user-admin-only):

A builder that creates its own projects. It owns every project it creates, so it can do anything inside them:

```json
{"type":"CREATE_USER","username":"assistant","password":"Assistant-pass-1","globalPermissions":["CREATE_PROJECT"]}
```

A developer on one existing project, able to change data, files and scripts there:

```json
{"type":"CREATE_USER","username":"assistant","password":"Assistant-pass-1",
 "projectPermissions":{"shop":"READ_WRITE"},"scriptPermissions":{"shop":"MANAGE"}}
```

A read-only analyst:

```json
{"type":"CREATE_USER","username":"analyst","password":"Analyst-pass-1","projectPermissions":{"shop":"READ"}}
```

Triggers, schedules, entrypoints, middlewares and static mounts the assistant saves run as this user afterwards, so
its grants are also what those can do once saved.

Pass the password through the `MPP_PASSWORD` environment variable, never `--password`: command-line arguments show in
the process list and end up stored in the host's configuration.

## Claude Code

Register the server once with `claude mcp add`:

```bash
claude mcp add --transport stdio --scope user mpp --env MPP_PASSWORD="$MPP_PASSWORD" -- java -jar /path/to/mpp.jar --mcp --host db.example.com --user assistant
```

Put the server's name before `--env`: `--env` takes several values, so a name after it is read as one more variable.

`--scope` decides where the registration lives:

- `local` (the default) is for you, in the current project only.
- `project` writes it to `.mcp.json` in the project, for everyone who works on it.
- `user` is for you, in every project.

Claude Code starts the server in the project directory, which is then the [local root](#connection-options) the upload
and download tools are confined to.

To share the server with a team, commit a `.mcp.json` like this one; `${MPP_PASSWORD}` is read from each person's
environment, so no password is committed:

```json
{
  "mcpServers": {
    "mpp": {
      "command": "java",
      "args": ["-jar", "/path/to/mpp.jar", "--mcp", "--host", "db.example.com", "--user", "assistant"],
      "env": {"MPP_PASSWORD": "${MPP_PASSWORD}"}
    }
  }
}
```

Run `/mcp` in Claude Code to see the server connected with its tools, then ask Claude to call `session_info`, which
answers with the server, the user and the local root the session uses.

## Claude Desktop

Open Settings, then Developer, then Edit Config, or edit the file directly:

- macOS: `~/Library/Application Support/Claude/claude_desktop_config.json`
- Windows: `%APPDATA%\Claude\claude_desktop_config.json`

Add the server under `mcpServers`:

```json
{
  "mcpServers": {
    "mpp": {
      "command": "/Library/Java/JavaVirtualMachines/temurin-27.jdk/Contents/Home/bin/java",
      "args": ["-jar", "/Users/alice/mpp/mpp.jar", "--mcp", "--host", "db.example.com", "--user", "assistant",
               "--local-root", "/Users/alice/sites"],
      "env": {"MPP_PASSWORD": "Assistant-pass-1"}
    }
  }
}
```

- Give `command` the absolute path of `java`: Claude Desktop doesn't start servers from your shell, so it doesn't see
  your `PATH`. `/usr/libexec/java_home -v 27` prints it on macOS; on Windows it is under `C:\Program Files\...\bin\java.exe`.
- Always pass `--local-root`. Claude Desktop may start servers in `/`, and the upload and download tools refuse to work
  from a filesystem root.
- The password sits in this file, so keep the file readable by you only.

Restart Claude Desktop. The server then shows as connected in the Developer settings and its tools appear in the chat.

## Other MCP hosts

Any host that starts stdio servers needs the same three things: a `command`, its `args` and an `env`.

The Agent SDK in TypeScript:

```ts
import { query } from "@anthropic-ai/claude-agent-sdk";

for await (const message of query({
  prompt: "List my MPP projects",
  options: {
    mcpServers: {
      mpp: {
        command: "java",
        args: ["-jar", "/path/to/mpp.jar", "--mcp", "--host", "db.example.com", "--user", "assistant"],
        env: { MPP_PASSWORD: process.env.MPP_PASSWORD! },
      },
    },
    allowedTools: ["mcp__mpp__list_projects"],
  },
})) {
  console.log(message);
}
```

Cursor (`~/.cursor/mcp.json`) takes the same `mcpServers` block as Claude Desktop. VS Code's `.vscode/mcp.json` calls
the map `servers`, wants `"type": "stdio"` on the entry, and can prompt for the password once instead of storing it:

```json
{
  "inputs": [{"type": "promptString", "id": "mpp-password", "description": "MPP password", "password": true}],
  "servers": {
    "mpp": {
      "type": "stdio",
      "command": "java",
      "args": ["-jar", "/path/to/mpp.jar", "--mcp", "--host", "db.example.com", "--user", "assistant"],
      "env": {"MPP_PASSWORD": "${input:mpp-password}"}
    }
  }
}
```

## Without a local Java: Docker

The server's image carries the jar and a Java runtime, so a machine with Docker needs nothing else:

```bash
docker run -i --rm -e MPP_PASSWORD -v "$PWD":/work -w /work mpp java -jar /app/app.jar --mcp --host host.docker.internal --user assistant --local-root /work
```

- `-i` keeps standard input open, which the protocol runs on. Leave out `-t`.
- `-e MPP_PASSWORD` passes the variable from your environment without writing its value on the command line.
- The bind mount is the only local directory the upload and download tools can see, and `--local-root /work` confines
  them to it. The image runs as the user `mpp`, so the mounted directory must be writable by it for downloads.
- `host.docker.internal` reaches a server on the same machine with Docker Desktop. On Linux add
  `--add-host=host.docker.internal:host-gateway`, or give the server's address.

A host starts its servers without a shell, so `"$PWD"` in an `args` array reaches Docker as the literal text `$PWD` and
the mount fails. Either mount a fixed directory (`-v /Users/alice/sites:/work`, with `docker` as the `command` and the
rest as `args`), or run the command through `sh -c`, which expands `$PWD` to the directory the host started the server
in:

```json
{
  "mcpServers": {
    "mpp": {
      "command": "sh",
      "args": ["-c", "exec docker run -i --rm -e MPP_PASSWORD -v \"$PWD\":/work -w /work mpp java -jar /app/app.jar --mcp --host host.docker.internal --user assistant --local-root /work"],
      "env": {"MPP_PASSWORD": "${MPP_PASSWORD}"}
    }
  }
}
```

In Claude Code the same registration, for every project, is:

```bash
claude mcp add --transport stdio --scope user mpp --env MPP_PASSWORD="$MPP_PASSWORD" -- sh -c 'exec docker run -i --rm -e MPP_PASSWORD -v "$PWD":/work -w /work mpp java -jar /app/app.jar --mcp --host host.docker.internal --user assistant --local-root /work'
```

- The single quotes keep your shell from expanding `$PWD` when you register the server, so it is expanded each time a
  session starts, and every project's directory becomes that session's `/work`.
- `exec` replaces the shell with `docker`, so stopping the server stops the container too.
- Use the `sh -c` form only with a host that starts servers in your project directory, like Claude Code. Claude Desktop
  may start them in `/`, which would mount your whole disk as `/work`: give it a fixed directory instead. Windows has no
  `sh`, so it takes a fixed directory too.

## Connection options

| Option | Default | Meaning |
|---|---|---|
| `--host` | `127.0.0.1` | The server's address |
| `--port` | `8989` | The server's client port |
| `--user` | `admin` | The user every call runs as |
| `MPP_PASSWORD` (or `--password`) | none | That user's password; required |
| `--tls` | off | Connect with TLS |
| `--insecure` | off | With `--tls`, skip the certificate check |
| `--local-root` | the working directory | The only local directory the upload and download tools may read or write |

The session logs in once at start. A wrong password or an unreachable server stops it at once (see
[Troubleshooting](#troubleshooting)).

### TLS

With `--tls` the server's certificate is checked against the Java trust store, together with its host name. A
certificate from a public CA works as is. For a private CA, point Java at a trust store holding it; the flags go before
`-jar`:

```bash
java -Djavax.net.ssl.trustStore=/path/to/truststore.p12 -Djavax.net.ssl.trustStorePassword=changeit -jar /path/to/mpp.jar --mcp --tls --host db.example.com --user assistant
```

`--insecure` turns the check off and is only for the self-signed certificate a development server generates. It warns
on standard error, which the host shows in the server's log. See [TLS / secure connections](operations.md#tls--secure-connections)
for the server side.

## What you can do

Each tool runs the operation of the same name, upper-cased, with the same fields as the request in the
[protocol reference](protocol.md#operations).

| Area | Tools |
|---|---|
| Projects and collections | `list_projects`, `create_project`, `set_project_quotas`, `drop_project`, `list_collections`, `create_collection`, `drop_collection` |
| Documents and queries | `save`, `bulk_save`, `find_by_id`, `delete`, `aggregate` |
| Indexes and schemas | `create_index`, `drop_index`, `reindex`, `save_schema`, `delete_schema`, `get_schema` |
| Transactions | `start_transaction`, `commit_transaction`, `rollback_transaction`, `list_transactions`, `resolve_transaction` |
| Scripts and procedures | `run_script`, `save_procedure`, `delete_procedure`, `list_procedures`, `call_procedure`, `save_shared_module`, `delete_shared_module`, `list_shared_modules`, `list_script_runs`, `cancel_script_run` |
| Triggers and schedules | `save_trigger`, `test_trigger`, `delete_trigger`, `list_triggers`, `list_trigger_runs`, `resolve_trigger_run`, `save_schedule`, `delete_schedule`, `list_schedules` |
| HTTP entrypoints and middlewares | `save_entrypoint`, `delete_entrypoint`, `list_entrypoints`, `close_live_streams`, `save_middleware`, `delete_middleware`, `list_middlewares` |
| Static mounts | `save_static_mount`, `delete_static_mount`, `list_static_mounts` |
| Project resources | `save_resource`, `delete_resource`, `list_resources` |
| Project files | `write_file`, `read_file`, `stat_file`, `list_files`, `delete_file`, `move_file`, `make_directory` |
| Users | `create_user`, `delete_user`, `change_permissions`, `set_password`, `set_project_owners`, `list_users` |
| Server | `server_info`, `get_project_stats` |
| Local files, HTTP and the session | `upload_directory`, `download_directory`, `upload_file`, `download_file`, `http_request`, `session_info` |

The local tools work on the machine running the assistant, inside the local root: `upload_directory` copies a directory
into a project's files the way `--upload` does (each file written to a hidden sibling and moved into place),
`upload_file` copies one file in chunks, so it can be larger than one request, and the two downloads copy the other way,
refusing to replace a local file unless told to.

`http_request` checks what the assistant built the way a browser would: it sends one request to the server's
[HTTP listener](protocol.md#http-entrypoints) and returns the status line, the response headers and the body (text as
is, anything else as base64). It connects to the `--host` the session uses, at the port and with the TLS that
[`SERVER_INFO`](protocol.md#server_info) reports, so a proxy or a container's port mapping that moves the port defeats
it, and with the listener off (`httpPort=0`) it answers an error. The `path` starts with the project
(`/todo/todos?done=true`), a string `body` goes out as `text/plain` and any other JSON value as `application/json`,
`bodyBase64` carries raw bytes, and a `Host` header tests `httpHostProjects` routing. The request is anonymous, like any
HTTP caller's, and the entrypoint runs as its definer, so a `POST` or a `DELETE` changes data.

`save_resource` stores a project's configs, secrets and services (see [`SAVE_RESOURCE`](protocol.md#save_resource)). A
secret's value is never listed back, but one you hand the assistant passes through the model's context like anything
else you type, and so through the host and its provider: set secrets yourself with a client or the VS Code extension,
and let the assistant work with their names. `list_resources` shows `hasValue` for a secret, so the assistant can see
that it is set without reading it.

The server also hands the assistant the protocol, scripting and project-files references as MCP resources, one per
heading (`mpp://protocol/save_entrypoint`, `mpp://simplejs/the-db-module`, `mpp://files/static-sites`), so it can look
up a field instead of guessing. Every tool's description names the resource that documents it.

A first prompt that builds a small app:

> Create a project `todo`, with a `todos` collection whose documents need a `title`. Add a procedure that lists
> the todos, serve it at `GET /todos`, then upload the `./site` directory to `/public`, serve it at `/` and check both
> over HTTP.

### What an app exposes

Everything an app serves over HTTP is public: the HTTP listener asks for no credentials. An entrypoint runs its
procedure as its definer, the user the session acts as, for anyone who can reach the port, so a `DELETE` entrypoint deletes
for everyone; a static mount serves every file under its directory. The tool descriptions and the session's instructions
tell the assistant this, but it builds what it's asked for. Before an app is reachable by anyone but you:

- Let the assistant act as a user with only the grants the app needs (see [Choose the user it acts as](#choose-the-user-it-acts-as)):
  that is the most an entrypoint it saves can do.
- Ask for an `INGRESS` [middleware](protocol.md#middlewares) that rejects requests without a valid token in front of the
  entrypoints that write, or all of them.
- Keep private files out of a mounted directory.
- Keep the HTTP port off the network until then: `httpBindAddress` (see
  [HTTP entrypoints](operations.md#http-entrypoints)) binds it to one interface, such as `127.0.0.1`.

### Operations without a tool

Fourteen operations have no tool:

- `AUTHENTICATE`: the session's user is fixed when it starts, so the assistant can't switch identity.
- `CLOSE_CONNECTION`: the session owns its connection, and closes it when the host stops the server.
- `LISTEN` and `STOP_LISTEN`: their updates arrive unasked on the connection, which the request-and-reply tools can't
  carry.
- `DEBUG_ATTACH`, `DEBUG_CONFIGURE`, `DEBUG_SET_BREAKPOINTS`, `DEBUG_CONTROL`, `DEBUG_STACK_TRACE`, `DEBUG_SCOPES`,
  `DEBUG_VARIABLES`, `DEBUG_EVALUATE`, `DEBUG_SOURCE` and `DEBUG_DETACH`: a debug session lives on the connection that
  attached it and reports pauses unasked, and stepping through a run is interactive, so it belongs in an editor's
  debugger, not in one-shot tools.

## Limits

- A reply longer than 100,000 characters is cut, and the assistant is told how long it was and to narrow the request
  (a `LIMIT` step, a `MAP` that keeps fewer fields, a `READ_FILE` length).
- A session runs one call at a time, in order.
- `http_request` reads a response body of at most 16 MiB and waits at most 310 seconds for it, a little over the longest
  entrypoint timeout (`entrypointMaxTimeoutMs`).
- A [transaction](protocol.md#transactions) is rolled back by the server after `transactionIdleTimeoutMs` (30 s by
  default) without a request, and a slow model turn can take that long. The next call then answers `409-16`.
- If the connection drops during a call, that call reports that its outcome is unknown, because a write may have
  landed, and it is not sent again. The next call reconnects and logs in again; if a transaction was open, it reports
  that the server rolled it back.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| The server shows as failed and the log says `authentication refused` | Exit code 3: a wrong user or password. Check `MPP_PASSWORD` in the host's `env` |
| The log says `cannot connect to ...` | Exit code 3: the host or port is wrong, or a firewall is in the way. `java -jar mpp.jar --health --host ... --port ...` checks it without a password |
| The log says `a password is required` or `unknown argument` | Exit code 2: a usage error; the log prints the usage |
| A tool answers `FORBIDDEN` with a `403-...` code | The user lacks the grant. An admin changes it with [`CHANGE_PERMISSIONS`](protocol.md#change_permissions-admin-only) |
| `... is outside the local root ...` | The path is outside `--local-root`. Restart with a wider one |
| `... is a filesystem root, so local files are off` | The host started the server in `/`. Pass `--local-root` |
| `409-16` after a pause | The transaction went idle and was rolled back. Start a new one and keep its calls together |
| The TLS handshake fails | The certificate isn't trusted: see [TLS](#tls) |
| Admin tools like `create_user` are missing | Expected: the user isn't an admin |

Where the server's log is: in Claude Code, `/mcp` shows the server's state and `claude --debug` prints its output; in
Claude Desktop, `~/Library/Logs/Claude/mcp-server-mpp.log` on macOS and `%APPDATA%\Claude\logs` on Windows.
