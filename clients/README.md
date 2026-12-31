# MPP client libraries

The official clients, one directory per language. Each one supports every operation a client needs, has a fluent query
builder, and handles pooling, retries, transactions and live queries for you.

None of them is published yet. The table shows where each one will be; until then, each guide says how to build it from
this repository. The npm package called `mpp-client` belongs to an unrelated project: don't install that one.

| Client | Directory | Registry |
|---|---|---|
| Java | [`java/`](java/README.md) | Maven Central (`io.github.christiancg:mpp-client`) |
| Spring Data and Spring Boot | [`java/`](java/README.md#spring-data-and-spring-boot) | Maven Central (`io.github.christiancg:mpp-spring-data`, `mpp-spring-boot-starter`) |
| TypeScript and JavaScript (Node.js) | [`typescript/`](typescript/README.md) | npm (`mpp-client`) |
| Python (sync and asyncio) | [`python/`](python/README.md) | PyPI (`mpp-client`) |
| .NET (C#, with LINQ) | [`dotnet/`](dotnet/README.md) | NuGet (`Mpp.Client`) |
| VS Code extension (built on the TypeScript client) | [`vscode/`](vscode/README.md) | VS Code Marketplace and Open VSX (`christiancg.mpp-vscode`) |

An AI assistant doesn't need a library: the server jar runs as a Model Context Protocol server with `--mcp` (see
[connecting an AI assistant](../docs/mcp.md)).

## The shared contract

[`protocol/`](protocol/README.md) is not a client. It holds the contract every client is tested against: the list of
operations, error codes and custom types, generated from the server, and the exact requests and replies each client
has to produce and understand. The server checks the same files, so a new operation or error code fails the server's
build until it has fixtures, and each client's build until that client supports it.

The protocol itself, and what a new client has to get right, is in the [wire protocol reference](../docs/protocol.md).

## Versioning

Each client is versioned and released on its own, from a `<language>-client-vX.Y.Z` tag. Its release notes name the
`protocolVersion` it speaks and the lowest server release that speaks it, the first `vX.Y.Z` tag whose server has that
`protocolVersion` (see [compatibility](../docs/compatibility.md#client-libraries)). A client release refuses to publish
until such a server release exists, so a server that raises `protocolVersion` is released before its clients. The VS Code
extension is released the same way from a `vscode-extension-vX.Y.Z` tag; a tag with a `-suffix` publishes `X.Y.Z` as a
Marketplace pre-release.
