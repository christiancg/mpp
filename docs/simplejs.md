# SimpleJS

SimpleJS is the JavaScript engine built into MPP, so you can run your own code inside MPP: ad-hoc scripts,
procedures, triggers, scheduled procedures and pipeline steps. Like everything else in the
project it has no dependencies. The lexer, parser, interpreter and regex engine are all written here.

This document is about writing scripts: what the language supports, where a script can run, what it receives and
returns, the `db` module, the project's configs, secrets and services, and the limits of the sandbox. The request formats live in [protocol.md](protocol.md).

Every module and global described here has type declarations in `clients/vscode/media/`. The VS Code extension copies
them into each mirror, so the editor completes and checks a procedure against exactly what the engine offers (see
[its README](../clients/vscode/README.md#the-mirror)).

## The language

The engine follows ES2026 and is always strict. There is no sloppy mode, so assigning to an undeclared name is a
`ReferenceError` and `this` in a plain function call is `undefined`.

What you get is the modern language:

- the full expression grammar and control flow, functions, arrows, closures and classes (private members, static
  blocks, accessors, `new.target`)
- destructuring, spread and rest, template and tagged-template literals
- generators, `async`/`await`, async generators and `for await`, iterators and the iterator helpers
- symbols, proxies and `Reflect`, property descriptors, `Object.freeze`
- modules, with static and dynamic `import` and every form of `export`
- `using` and `await using`
- BigInt, typed arrays, `ArrayBuffer` and `DataView`
- regular expressions with every flag (`dgimsuvy`)
- the standard library, `structuredClone`, `queueMicrotask`, timers, `console`, `crypto`, the whole `Temporal` API and
  [`Intl`](#intl)

`console` has every method of Node's: `log`, `info`, `warn`, `error`, `debug`, `trace`, `dir`, `dirxml` and `table` write a
line each (`table` prints its values, not a grid), `assert(condition, ...data)` writes `Assertion failed` when the condition
is falsy, `count`/`countReset`, `time`/`timeLog`/`timeEnd` (milliseconds, three decimals) and `group`/`groupCollapsed`/
`groupEnd` (two spaces of indentation per level) keep their state for the run, and `clear` and `timeStamp` do nothing.
Unlike Node, an object prints as `[object Object]` and an array as its elements joined with commas: log
`JSON.stringify(value)`, or `inspect(value)` from [`util`](#events-util-url-querystring-and-crypto).

`Date`, `Temporal.Now`, `Intl`, `toLocaleString` and `localeCompare` use `scriptTimeZone` and `scriptLocale` (UTC and
en-US by default), not the machine's, so every node answers the same. Numbers turn into text exactly as they are written to a
document.

`crypto` has ten functions of its own and [`crypto.subtle`](#web-crypto-cryptosubtle), the standard Web Crypto API:
`crypto.randomUUID()`, `crypto.getRandomValues(typedArray)`,
`crypto.hash(algorithm, data[, encoding])`, `crypto.hmac(algorithm, key, data[, encoding])`,
`crypto.pbkdf2(algorithm, password, salt, iterations, keyLength[, encoding])`,
`crypto.sign(algorithm, privateKey, data[, encoding])`, `crypto.verify(algorithm, publicKey, data, signature[,
encoding])`, `crypto.encrypt(algorithm, key, data, options)`, `crypto.decrypt(algorithm, key, data, options)` and
`crypto.timingSafeEqual(a, b)`. For `hash`, `hmac` and `pbkdf2` the algorithm is `sha-1`, `sha-256`, `sha-512` or `md5`; keys, passwords,
salts and data are strings (UTF-8), a `Buffer` or other typed array, a `DataView` or an `ArrayBuffer`; the answer is hex (the default), `base64`, `base64url` (no
padding) or a `Buffer` with `"buffer"`. `pbkdf2` takes 1 to 10,000,000 iterations and a key of 1 to 1024 bytes, and
every iteration counts against the run's instruction budget and deadline. They exist so a script can compute the
logins of wire protocols it speaks through [`net`](#the-net-module) (SCRAM, MySQL's password scramble). Unlike
`crypto.subtle` they are synchronous, because a procedure computing a hash wants the value, not a promise.

`timingSafeEqual(a, b)` compares two `Buffer`s, typed arrays, `DataView`s or `ArrayBuffer`s in a time that doesn't
depend on where they first differ, so checking a webhook signature or an API key doesn't leak how much of it was
right. Both must have the same byte length, or it throws a `RangeError`; compare digests of equal size, such as two
`crypto.hmac(..., "buffer")` results. Anything that isn't binary throws a `TypeError`.

`sign` and `verify` take the JOSE algorithm names, because each one fixes the hash, the padding and the signature
format, which is what a JWT, a cloud service account or a push service checks:

| Algorithm | Scheme | Key |
|---|---|---|
| `RS256`, `RS384`, `RS512` | RSA PKCS#1 v1.5 with SHA-256/384/512 | RSA |
| `PS256`, `PS384`, `PS512` | RSA-PSS with SHA-256/384/512, MGF1 with the same hash, a salt as long as the hash | RSA or RSA-PSS |
| `ES256`, `ES384`, `ES512` | ECDSA with SHA-256/384/512; the signature is the raw `r` and `s` (64, 96 or 132 bytes), as JWT and WebCrypto use, not DER | EC on P-256, P-384 or P-521 |
| `EdDSA` (or `Ed25519`) | Ed25519 (64-byte signatures) | Ed25519 |

The private key is unencrypted PEM: `PRIVATE KEY` (PKCS#8), `RSA PRIVATE KEY` or `EC PRIVATE KEY`, the same formats as
the `key` option of `net` and `fetch`. The public key is a `PUBLIC KEY`, an `RSA PUBLIC KEY` or a `CERTIFICATE`, whose
key is used. Either key can also be a JWK object (`kty` `RSA`, `EC` or `OKP`), such as an entry of the JWK set Google,
Auth0, Cognito, Okta or Azure AD publish, or a `CryptoKey` from `crypto.subtle`. `sign` answers like `hash` (hex, `base64`, `base64url` or `"buffer"`). `verify` answers `true` or `false`;
the signature is a `Uint8Array` or a string in the `encoding` given (hex by default, `base64` or `base64url`), and one
that can't be decoded or has the wrong length is just `false`. An unknown algorithm, a key that can't be read or that
doesn't fit the algorithm (an EC key for `RS256`, a P-384 key for `ES256`) is a `TypeError`. A JWT is three lines:

```js
const segment = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");
const input = segment({ alg: "RS256", typ: "JWT" }) + "." + segment({ iss: account, exp: now + 3600 });
const jwt = input + "." + crypto.sign("RS256", privateKeyPem, input, "base64url");
```

`encrypt` and `decrypt` are AES-GCM, authenticated encryption: `aes-128-gcm`, `aes-192-gcm` or `aes-256-gcm`, with a
key of exactly 16, 24 or 32 bytes (binary, or a string taken as UTF-8). The options are `iv` (a non-empty
`Uint8Array`, `ArrayBuffer` or `DataView`; 12 random bytes from `crypto.getRandomValues`, never reused with the same
key), `additionalData` (authenticated but not encrypted), `tagLength` (96, 104, 112, 120 or 128 bits, 128 by default)
and `encoding`. `encrypt` answers the ciphertext followed by the tag, the layout WebCrypto and most services use, as a
`Buffer`, or as hex, `base64` or `base64url` when `encoding` says so. `decrypt` takes that ciphertext in any of those
binary forms, or as a string in the `encoding` given, and answers the plaintext as a `Buffer`. A wrong key, iv or additional data,
or a changed ciphertext, throws `crypto.decrypt: authentication failed`; nothing is ever returned unauthenticated.

```js
const iv = crypto.getRandomValues(new Uint8Array(12));
const sealed = crypto.encrypt("aes-256-gcm", key, JSON.stringify(secret), { iv, encoding: "base64" });
const opened = JSON.parse(crypto.decrypt("aes-256-gcm", key, sealed, { iv, encoding: "base64" }).toString());
```

### Web Crypto (`crypto.subtle`)

`crypto.subtle` is the W3C Web Crypto API, so JWT/OAuth libraries such as `jose` and code written for browsers or
Node work unchanged. Every method returns a promise; a failure rejects with a `DOMException` (`NotSupportedError`,
`SyntaxError`, `InvalidAccessError`, `DataError`, `OperationError`) or a `TypeError`, as in browsers. Keys are
`CryptoKey` objects (`type`, `extractable`, `algorithm`, `usages`).

| Method | Algorithms |
|---|---|
| `digest` | `SHA-1`, `SHA-256`, `SHA-384`, `SHA-512` |
| `sign`, `verify` | `RSASSA-PKCS1-v1_5`, `RSA-PSS`, `ECDSA` (P-256, P-384, P-521), `Ed25519`, `HMAC` |
| `encrypt`, `decrypt` | `RSA-OAEP`, `AES-GCM`, `AES-CBC`, `AES-CTR` |
| `deriveBits`, `deriveKey` | `ECDH`, `X25519`, `HKDF`, `PBKDF2` |
| `wrapKey`, `unwrapKey` | `AES-KW` and every `encrypt` algorithm |
| `generateKey` | every key above but `HKDF` and `PBKDF2` |
| `importKey`, `exportKey` | `raw` (secret keys, EC and Ed25519/X25519 public keys; compressed EC points are accepted), `spki`, `pkcs8` and `jwk` |

```js
const jwks = await (await fetch("https://www.googleapis.com/oauth2/v3/certs")).json();
const [head, body, signature] = token.split(".");
const jwk = jwks.keys.find((key) => key.kid === JSON.parse(Buffer.from(head, "base64url").toString()).kid);
const key = await crypto.subtle.importKey("jwk", jwk, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]);
const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, Buffer.from(signature, "base64url"),
    new TextEncoder().encode(head + "." + body));
```

The engine's own limits: `generateKey` makes RSA keys of 1024 to 4096 bits (importing larger keys works), because key
generation can't be interrupted by the deadline; `PBKDF2` takes up to 10,000,000 iterations, each counted against the
instruction budget like `crypto.pbkdf2`.

### Known gaps and divergences

These are things a conformant engine has and SimpleJS gets wrong or lacks. None of them should matter for ordinary
procedure or trigger code.

- `arr[i] = v` with an index at or past 2^31 creates a named property instead of growing the array. `length`,
  `new Array(n)` and `Object.defineProperty` do reach indexes up to 2^32 - 1.
- `Object.defineProperty` with an object as the value of `length` throws a `RangeError`.
- A function written inside a template substitution (`${...}`) has no source text and no line number in a stack trace.
- `\p{...}` property escapes come from the JDK's Unicode data and don't match every code point the Unicode tables say
  they should.
- `\A`, `\z` and `\Z` work in a regular expression with the `u` or `v` flag, ahead of ES2026, where they are syntax
  errors. They match the start of the input, its end, and its end or just before a final line terminator, whatever the
  `m` flag says. Without `u` or `v` they still match the plain letter.
- `Intl` formats with the JDK's CLDR data rather than ICU, so a few outputs differ from browsers; see [`Intl`](#intl).
- `Temporal` doesn't support fixed offsets beyond ±18:00.

### Left out on purpose

These ES2026 features are not implemented, mostly because they would break the sandbox or make no sense in a short,
single-threaded run.

- `eval`, the `Function` constructor and its async and generator variants. No code is ever generated from a string.
  `Function` exists so `instanceof Function` works, but calling it throws.
- `ShadowRealm`.
- The non-Gregorian calendars, in `Intl.DateTimeFormat` and in `Temporal`, and `Intl.Locale`, `Intl.DisplayNames`,
  `Intl.Segmenter` and `Intl.DurationFormat`.
- `SharedArrayBuffer` and `Atomics`.
- `WeakRef` and `FinalizationRegistry`. `WeakMap` and `WeakSet` exist but hold their keys strongly.
- Loading modules from files, URLs or npm. A script can only import the built-in modules, procedures and shared
  modules, so an npm package is bundled into one module first (see [Using npm packages](recipes.md#using-npm-packages)). Ported
  Node code gets [`fs`](#the-fs-module), [`Buffer` and `path`](#buffer-and-path), [`zlib`](#the-zlib-module),
  [`events`, `util`, `url`, `querystring` and `crypto`](#events-util-url-querystring-and-crypto),
  [`assert` and `test`](#assert-and-test), [`stream`](#streams) and the [web APIs](#web-apis), but a package written for
  Node's runtime may need more of it (Node's `net` and `tls` sockets, `process`, `require`, `__dirname`),
  which is not what this is. Raw TCP is the [`net` module](#the-net-module), with its own promise API; a Node-style
  `net.Socket` can be written in JS on top of it. UDP is not offered.
- `Symbol.species` (only `Buffer` has one, so `map`, `filter` and `subarray` on a `Buffer` give a `Buffer`), the
  `with` statement, proper tail calls and leap seconds.
- Proposals that missed ES2026, such as decorators, `Iterator.zip` and `JSON.rawJSON`.

## Where scripts run

| Surface | Runs as | `db`, `fetch`, `net` and `resources` | `fs` | Budgets | Console |
|---|---|---|---|---|---|
| `RUN_SCRIPT` | the caller | yes | yes | `script*` | returned |
| `CALL_PROCEDURE` | the caller | yes | yes | `script*` | returned |
| After trigger | the trigger's definer | yes | yes | `script*`, `triggerTimeoutMs` | logged |
| Before trigger | no one, it can't touch stored data | no | no | `beforeTrigger*` | discarded |
| Schedule | the schedule's definer | yes | yes | `script*`, `scheduleTimeoutMs` | logged |
| HTTP entrypoint | the entrypoint's definer | yes | yes | `script*`, `entrypointTimeoutMs` | not returned |
| HTTP middleware | the middleware's definer | yes | yes | `script*`, the entrypoint's deadline | not returned |
| [Service](#services) | the service's definer | yes, but no `db.transaction` | yes | `serviceTurn*` per turn | logged |
| Script operator | the query's caller | no | no | `scriptOperator*` | discarded |

`Buffer`, `path`, `zlib` and the [web APIs](#web-apis) work everywhere, before triggers and script operators
included, since they touch nothing but the script's own values.

### Ad-hoc scripts and procedures

[`RUN_SCRIPT`](protocol.md#run_script) takes a `project`, the `script` source and an optional `args` object. A
script is scoped to that one project: any request it makes for another project is refused, `admin` included, so not
even an admin's script can read `admin/users`. The scoped name is `db.name`, so the same script runs anywhere.

```js
import db from "db";
import args from "args";
const user = db.findById(db.name, "users", args.userId);
console.log(`found ${user._id}`);
return { name: user.name };
```

A procedure is a named script. [`SAVE_PROCEDURE`](protocol.md#save_procedure) parses it right away, so a broken
procedure is refused when you save it (`400-13`, with the line and column) and not on somebody else's first call.
[`CALL_PROCEDURE`](protocol.md#call_procedure) runs it with the caller's authority, so calling a procedure never grants
more than the caller already has.

Running a script needs admin rights, ownership of the project or a `scriptPermissions` grant on it. The grant is
`NONE`, `RUN` or `MANAGE`. `RUN` lets you run scripts and call procedures, and `MANAGE` also lets you install
procedures, triggers and schedules (a trigger also needs `READ_WRITE` on its collection). Admins and owners have
`MANAGE` implicitly. Being allowed to run a script is separate from what the script can do: every operation it makes
is checked again against the caller's own permissions, and collection schemas still apply to its writes.

The errors are `403-2` scripting disabled, `404-4` unknown project, `400-10` source too large, `400-9` the script
threw or doesn't parse, `400-11` instruction or depth budget, `400-12` memory, `400-15` result too large, `400-20` the
result promise never settled, `400-30` an array past `scriptMaxArrayLength`, `408-1` timeout, `408-2` cancelled,
`503-6` too many scripts running and `409-6` a client transaction is open. The console output, metrics and stack come
back on every outcome, failures included.

### Imports between procedures

A script can import any procedure of its own project, so a library is just a procedure that exports instead of
returning. Saved as the procedure `pricing`:

```js
export function total(order) {
    return order.qty * order.price;
}
```

And used from any script of the same project:

```js
import db from "db";
import { total } from "procedures/pricing";
const order = db.findById(db.name, "orders", "o1");
return total(order);
```

Only exported bindings can be imported. A procedure written for `CALL_PROCEDURE`, with a top-level `return`, imports
as `{ default: undefined }`.

A script with an `import` or `export` is a module, so what it declares at its top level stays its own. Its imports,
`var`s, functions, classes and `let`/`const` never become properties of `globalThis`, and a procedure it imports can't
see them. So `import crypto from "crypto"` replaces the global `crypto` only inside that script: an imported library
still gets the global one, `crypto.subtle` and `crypto.hmac` included. An import binding is a constant, and assigning to
it is a `TypeError`, and `this` at the top level of a module (and in its top-level arrow functions) is `undefined`. A
script with neither keeps the rules of a classic script: a top-level `var` or function becomes a property of
`globalThis`, and top-level `this` is `globalThis`.

`SAVE_PROCEDURE` refuses an import it can't resolve (`400-18`), so install a library before the procedures that use
it. At run time a missing or disabled procedure is `Cannot find module`. A module runs at most once per run, a module
that threw keeps throwing the same error, and a cycle throws `Circular import of module '...'`. Imported code shares the
importer's budgets and deadline, and it runs with the importer's authority: importing changes what code you can reach,
never what it is allowed to do.

Reading the code is a separate right. If the caller doesn't have `MANAGE` on the project (and isn't its owner or an
admin), they can run imported code but `toString()` of an imported function shows only the `[native code]` stub.

Besides `procedures/<name>` and [`shared/<name>`](#shared-modules) there are the built-in modules: `args` (the
request's `args`), `db`, [`resources`](#project-resources) and `script`, the [`middleware`](#http-middlewares) and
[`live`](#live-entrypoints) modules of their own surfaces, and the ones shaped like Node's described below (`fs`, `net`,
`crypto` and the rest). `script` has `importText(source[, moduleId])`, which runs a string as a module and is off unless
`scriptTextImportEnabled` is on. Procedure and shared-module imports can be switched off with
`scriptProcedureImportEnabled`.

### Shared modules

A driver or a utility library that many projects need is saved once, by an admin, as a shared module
([`SAVE_SHARED_MODULE`](protocol.md#save_shared_module-admin-only)), and shared with a list of projects or with every
project. A script of any of those projects imports it with the `shared/` prefix:

```js
import { connect } from "shared/postgres";
const client = await connect({ host: "pg", user: "app" });
return await client.query("select 1");
```

It works wherever procedure imports work: `RUN_SCRIPT`, `CALL_PROCEDURE`, triggers, schedules,
entrypoints and middlewares. A project the module isn't shared with gets `Cannot find module 'shared/postgres'`, and
`SAVE_PROCEDURE` refuses the import (`400-18`). [`LIST_SHARED_MODULES`](protocol.md#list_shared_modules) tells anyone
what is available to the projects they can see.

Imported code runs exactly like an imported procedure: with the importer's authority, budgets and deadline, once per
run, and with its source hidden from `toString()` for a caller without script `MANAGE` on the running project. A
re-saved module is picked up by the next run, never in the middle of one.

A shared module can import the built-in modules and other shared modules, but not a procedure, not the `script`
module and not a name computed at run time, so its behaviour never depends on the project that imports it. Each
`shared/` import must be shared with at least every project the importing module is.

Deleting a shared module, or taking a project off its list, is never refused: scripts that still import it fail when
they run. Dropping a project takes it off every module's list, so a project created later under that name starts
with nothing.

### Project resources

A project's resources are named objects that every script of the project reads through the built-in `resources`
module. A `CONFIG` holds any JSON value (feature flags, endpoints, tuning numbers), a `SECRET` holds a password, token
or key that is sealed on disk and never sent back to a client, and a `SERVICE` is a long-running module, such as a
connection pool, that the project's scripts call. Clients manage them with
[`SAVE_RESOURCE`](protocol.md#save_resource), [`DELETE_RESOURCE`](protocol.md#delete_resource) and
[`LIST_RESOURCES`](protocol.md#list_resources). Saving and deleting need script `MANAGE`.

```js
import resources from "resources";
import args from "args";

const flags = resources.get("featureFlags");
const pg = resources.get("pgPool");
const rows = await pg.query("select * from orders where id = $1", [args.id]);
return { rows, beta: flags.beta };
```

| Call | Answers |
|---|---|
| `resources.get(name)` | a config's value, a secret's value as a string, or a service's stub |
| `resources.has(name)` | whether the project has an enabled resource of that name, without unsealing or starting anything |
| `resources.names()` | the names of the project's enabled resources, sorted |
| `resources.instantiate(name)` | a service's module evaluated inside the run, for [tests](#testing-code-that-uses-resources); `RUN_SCRIPT` only |

- A name follows the procedure rule (3-64 letters, digits, `_` and `-`) and is compared exactly. A disabled resource
  counts as missing, and `get` of a missing one throws `Error: resources: no resource 'x'`. `get` never answers
  `undefined` for a resource it couldn't read: that is an `Error` too.
- `get` reads the stored definition on every call, so a re-saved config is seen by the next `get`, never halfway
  through a value, and every call answers a fresh copy.
- `resources` works wherever `db` does ([Where scripts run](#where-scripts-run)), services included. In a before
  trigger or a script operator `import resources from "resources"` still works, so a shared module loads there, but
  every call throws `resources is not available here`.
- A [shared module](#shared-modules) may import `resources`. The names resolve against the project of the run that
  imports it.

Any script that runs in the project reads every resource, whoever it runs as, so a user with script `RUN` can read
every secret with a script that returns it. Secrets keep credentials out of source code, clients and logs; they don't
hide them from the people allowed to run code in the project.

#### Configs and secrets

`get` answers a config's value frozen: a string, number or boolean as it is, an object or array frozen at every level,
so a script can't change what the next `get` sees. A secret always answers a string: its value when it was saved as
one, and the value's JSON text otherwise, so `{"user":"app","password":"..."}` is read with `JSON.parse`:

```js
import resources from "resources";

const key = resources.get("stripeKey");
const res = await fetch("https://api.stripe.com/v1/charges", {
    method: "POST",
    headers: { authorization: `Bearer ${key}` },
    body: new URLSearchParams({ amount: "1000", currency: "usd" }),
});
const { user, password } = JSON.parse(resources.get("dbLogin"));
```

- A secret is sealed with AES-256-GCM under the server's resource key (`resourceKeyPath`) before it is written, so the
  definition file, its copies on the other nodes of a cluster and any copy of the data directory hold only ciphertext.
  The sealed value is bound to its project and name: copied into another resource's file, it doesn't unseal.
- No answer over the wire carries a secret's value, not even `LIST_RESOURCES` with `includeValues` for an admin. A
  client sets it, scripts read it. Saving a secret again without `value` keeps the sealed one, so its description and
  `enabled` can change without resending it.
- A config or secret value takes at most `resourceMaxValueBytes` (64 KiB) as JSON, and a project holds at most
  `maxResourcesPerProject` (256) resources of every kind together.
- A secret that can't be unsealed throws `Error: resources: secret 'x' cannot be unsealed`. The reason, with the key
  ids involved, goes to the server log only. It happens when the key file was replaced or the definition file was
  tampered with, and saving the secret again fixes it.

#### Services

A service is a module that stays loaded between runs, so it can hold what is expensive to build: a pool of Postgres
connections, a client that authenticated once, a warm cache. Its exported functions are what other scripts call, all
but `start` and `stop`, which are its lifecycle hooks.

Saved as the service `pgPool`, with a Postgres driver written on [`net`](#the-net-module) and shared as
[`shared/postgres`](#shared-modules), a config `pgSettings`
(`{"host": "pg.internal", "port": 5432, "user": "shop", "dbname": "shop", "poolSize": 4}`) and a secret
`pgPassword`:

```js
import resources from "resources";
import { connect } from "shared/postgres";

const settings = resources.get("pgSettings");
const idle = [];
const waiting = [];
let opened = 0;

async function openConnection() {
    opened++;
    try {
        return await connect({
            host: settings.host, port: settings.port, user: settings.user, dbname: settings.dbname,
            password: resources.get("pgPassword"),
        });
    } catch (error) {
        opened--;
        throw error;
    }
}

async function acquire() {
    if (idle.length > 0) {
        return idle.pop();
    }
    if (opened < settings.poolSize) {
        return openConnection();
    }
    return new Promise((resolve) => waiting.push(resolve));
}

function release(conn) {
    const next = waiting.shift();
    if (next) {
        next(conn);
    } else {
        idle.push(conn);
    }
}

export async function start() {
    idle.push(await openConnection());
}

export async function query(sql, params = []) {
    const conn = await acquire();
    try {
        return await conn.query(sql, params);
    } finally {
        release(conn);
    }
}

export async function stop() {
    for (const conn of idle) {
        await conn.close();
    }
}
```

Any procedure, trigger, schedule or entrypoint of the project then queries through it, and every call shares the same
four connections instead of opening its own:

```js
import resources from "resources";
import args from "args";

return await resources.get("pgPool").query("select * from orders where customer = $1", [args.customer]);
```

- `get` of a service answers a frozen stub with one method per exported function, each returning a promise. A call
  goes to the service's instance on this node and settles when the service's function returns, or when the promise it
  returned settles.
- Arguments and the result cross between the two runs as EJSON, the conversion a document goes through: functions are
  dropped, a cycle is a `TypeError`, a JS `Date` arrives as its ISO string (as it does through `db`), the custom types
  (`DbDateTime`, `DbTime`, `Geo`, `Vector`) survive, and a `Buffer` or `Uint8Array` arrives as a `Buffer` holding the
  same bytes, either way. A socket, a class instance or a closure stays in the service.
- An error the service's function throws reaches the caller as an `Error` with the same `name` and `message`. The
  service's stack stays in the service.
- `SAVE_RESOURCE` parses the source like a procedure's, so a broken service is refused when it is saved (`400-13`, with
  the line and column), and so is an import that doesn't resolve (`400-18`). Its exports are recorded then, and
  `LIST_RESOURCES` lists them.
- Saving a service makes you its definer, and it runs as you: `db` and `fs` are checked against your grants, as a
  schedule's are. Only you, a project owner or an admin may replace or delete it (`403-5`). If the definer is deleted
  or loses script `RUN`, the service is stopped and disabled with a `disabledReason` until someone saves it again.
  Configs and secrets have no definer.
- `db` works in a service but for `db.transaction`, which throws `db.transaction is not available in a service`: calls
  interleave on one event loop, so they would share one transaction. `fetch`, `net`, `fs`, timers and `resources`
  (other services included) work.
- `options` in `SAVE_RESOURCE` sets `idleTimeoutMs`, `callTimeoutMs` (at most `serviceMaxCallTimeoutMs`) and
  `maxPendingCalls` (at most `serviceMaxPendingCalls`). A missing one takes `serviceIdleTimeoutMs`,
  `serviceCallTimeoutMs` or `serviceMaxPendingCalls`.

#### A service's lifecycle

Each node runs at most one instance of each service, started by the first call that node gets, never by saving it.

- **Start.** The module's top level runs, then `start()` if it exports one, within `serviceStartTimeoutMs` (10 s).
  Calls that arrive meanwhile wait. When either throws or runs out of time, the waiting calls reject with
  `resources: service 'x' failed to start: <error>`, and so does every call for the next `serviceRestartBackoffMs`
  (1 s). The first call after that starts a new instance.
- **Calls.** A call takes no script slot (its caller holds one already), and a service doesn't show in
  `LIST_SCRIPT_RUNS` and can't be stopped with `CANCEL_SCRIPT_RUN`. A call waits at most `callTimeoutMs`, less when the
  caller's own deadline is nearer, then rejects with `resources: service call timed out`; the service still runs it to
  its end and the result is dropped. At most `maxPendingCalls` calls may be waiting or running at once, timed-out ones
  still running included, and one more rejects with `resources: service 'x' is busy`.
- **Retirement.** Re-saving or deleting the service, dropping its project, its definer being deleted or losing `RUN`,
  `idleTimeoutMs` (5 minutes) with no call, and shutting the server down all retire the instance. New calls go to a
  fresh instance at once, running the new source after a re-save. The calls the old instance is running get up to
  `serviceStopTimeoutMs` (2 s) to finish, then `stop()` runs with a `serviceStopTimeoutMs` of its own, then the
  instance ends: its sockets are closed and whatever is still pending rejects with `resources: service 'x' stopped`. A
  deploy fails no request that finishes within that bound. A shutdown stops every service once the client requests, the trigger queue and the
  schedule queue have drained, so a trigger or schedule run that calls a service during the drain still reaches it,
  and before the background queue drains and the write-ahead logs are checkpointed, so everything a service writes, its
  `stop()` included, lands before them. A trigger run a service's write queues after the trigger queue drained is
  already on disk and runs at the next start. From then on no instance starts on that node and every call rejects with
  `resources: service 'x' stopped`. An instance still running when the shutdown budget runs out is cancelled.
- **Failure.** A turn past one of its [budgets](#service-limits) fails the whole instance, since a call cut off halfway
  may have left shared state, such as the pool, broken. Every call waiting or running rejects with
  `resources: service 'x' failed: <error>`, `LIST_RESOURCES` shows the instance `FAILED` with its `lastError`, and the
  first call after `serviceRestartBackoffMs` starts a new one.
- At most `maxServicesPerNode` (64) instances run on one node. A call that would start one more rejects with a
  `TooManyServicesError`, and a run that lets it escape answers `503-24`. No client retries it, since the run may have
  written before the call; catch the error in the script to back off.
- A project runs at most its `services` [quota](protocol.md#set_project_quotas) of instances on one node
  (`maxServicesPerProject`, 16), and each running instance reserves `serviceTurnMaxMemoryBytes` of its
  `serviceMemoryBytes` quota (`serviceMaxMemoryBytesPerProject`, half the heap). A start past either rejects with a
  `ProjectServiceQuotaError`, `503-25` when it escapes, never retried; other projects keep starting theirs.
- A project's services share its `serviceInstructionsPerSecond` quota (`serviceMaxInstructionsPerSecondPerProject`,
  50 million), counted over the last 10 seconds on each node. Past it the next turn waits until the window falls
  under the share, so calls get slower instead of failing. Once a service is stopping its turns are no longer throttled, so the
  calls it is draining and its `stop()` hook still run, within `serviceStopTimeoutMs`. Every turn yields its
  thread when it ends, so a busy service doesn't hold a carrier between turns.
- With `servicesEnabled=false` a node starts none: `get` of a service throws
  `resources: service 'x' is not available`, though services can still be saved.
- Each lifetime, from start to stop or failure, is one `SERVICE` row in the [run history](#run-history), with the
  failure as its error. The service's console goes to the server log at `INFO`, each line starting with
  `SERVICE name=<name> project=<project> runId=<id>`.
- A service can't be debugged: a debug session never pauses it. Test its code with
  [`resources.instantiate`](#testing-code-that-uses-resources) instead.

#### Service limits

A service lives for minutes, so it has no deadline of its own. Its budgets are per turn instead: each call, timer and
finished socket read or `fetch` its event loop handles, with the promise callbacks it sets off, is one turn.

| Key | Bounds one turn's |
|---|---|
| `serviceTurnInstructionBudget` (10,000,000) | instructions |
| `serviceTurnTimeoutMs` (5 s) | time running JavaScript, checked as it runs. Waiting on a socket or a `fetch` between turns doesn't count |
| `serviceTurnMaxMemoryBytes` (64 MiB) | allocations, minus what the event loop still holds from earlier turns: pending promises, coroutines and timers |

- Past any of them the instance [fails](#a-services-lifecycle). As with a run's budgets, `try`/`catch` doesn't see it.
- Settled promises and finished coroutines are let go after each turn, so a service that answers a million calls
  doesn't grow. What it keeps on purpose, in module-level variables, is bounded only by `scriptHeapCeilingPercent`, so
  bound its caches yourself.
- A service holds up to `maxSocketsPerService` (32) sockets at once and has no byte budget, since a pool moves bytes for
  as long as it lives. `scriptNetAllowlist`, the connect and read timeouts, `fetch` and the other `script*` limits
  (call depth, log line length) apply as they do to a run.

#### Secrets and redaction

Every string a run got from a secret is replaced by `[secret:<name>]` wherever the run's text leaves it. For a secret
saved as another JSON value, that is both the text `get` answered and each string inside the value, so a field read
back with `JSON.parse` is masked too:

- the console lines it returns, writes to the server log (triggers, schedules, services) or sends to a debugger;
- the error message and stack of a failed run, and so the reply, its run history row and the server log line;
- the error fields and `t.diagnostic()` messages of a [test report](#assert-and-test), which are also cut at
  `scriptMaxLogLineChars`.

```js
const key = resources.get("stripeKey");
console.log(`calling with ${key}`); // logged as "calling with [secret:stripeKey]"
```

It guards against accidents, it isn't a boundary. Strings shorter than 4 characters are left alone, and so are the
run's return value, an exception or variable a paused debugger shows (which takes script `MANAGE`), a line logged before
the secret was read and anything made from the secret: a slice, its Base64, a hash. A service masks the secrets it read
itself, in its log lines and in the errors it sends back.

#### Testing code that uses resources

In a test (a `RUN_SCRIPT` that registers tests, see [`assert` and `test`](#assert-and-test)) two tools stand in for
resources:

- `mock.resource(name, value)` makes `resources.get(name)` answer `value` for the rest of the run, in the test file and
  in every procedure and shared module it imports, whether or not the project has that resource; `has` and `names`
  include it. A plain object with at least one function becomes a frozen service stub whose functions return promises,
  so the code under test awaits it as it would a real service. Any other value is answered as it is, so mock a secret
  with a string, as `get` answers it. It returns a
  handle with `restore()`; `t.mock.resource` restores itself when its test ends, and the newest double wins until it
  is restored. Outside a `RUN_SCRIPT` it throws like `mock.fetch`.
- `resources.instantiate(name)` evaluates a service's module inside the run and answers its exports, `start` and `stop`
  included, without touching the node's instance. The module runs with the run's authority and budgets, so the run's
  `mock.net` and `mock.fetch` doubles answer its sockets and requests. Its source stays hidden: `toString()` of its
  functions shows the `[native code]` stub. Outside a `RUN_SCRIPT` it throws a `TypeError`.

```js
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import resources from "resources";
import { totalFor } from "procedures/orders";
import { fakePostgres } from "procedures/pgTestServer";

describe("orders", () => {
    it("sums the rows the pool returns", async (t) => {
        t.mock.resource("pgPool", { query: () => [{ total: 40 }, { total: 2 }] });
        assert.equal(await totalFor("c1"), 42);
    });

    it("speaks to Postgres through the service's own code", async (t) => {
        t.mock.resource("pgSettings", { host: "pg.test", port: 5432, user: "shop", dbname: "shop", poolSize: 1 });
        t.mock.resource("pgPassword", "test-password");
        t.mock.net((peer) => fakePostgres(peer));
        const pool = resources.instantiate("pgPool");
        await pool.start();
        assert.deepEqual(await pool.query("select 1 as one"), [{ one: 1 }]);
        await pool.stop();
    });
});
```

#### In a cluster

Configs, secrets and services replicate like procedures: every node holds the same definitions, sealed values included.
Every node needs the same resource key file to read the secrets, and a node whose key differs is refused at the
handshake ([clustering.md](clustering.md#project-resources)).

A service runs separately on every node: each node starts its own instance on the first call it gets, so a pool of 4
connections in a 3-node cluster can open 12. A re-save or delete retires each node's instance when the change reaches
that node, and `LIST_RESOURCES` describes the instance of the node that answered.

#### Errors

| Thrown | When |
|---|---|
| `Error: resources: no resource 'x'` | No enabled resource has that name, or the service was deleted or disabled before the call |
| `Error: resources: secret 'x' cannot be unsealed` | The secret was sealed under another key or its file was changed; the server log says which |
| `Error: resources: resource 'x' cannot be read` | Its definition file can't be read; the server log says why |
| `Error: resources: service 'x' is not available` | `get` of a service on a node with `servicesEnabled=false` |
| `TypeError: resources: service 'x' has no function 'f'` | A stub called after a re-save removed that export |
| `TooManyServicesError` | The node runs `maxServicesPerNode` instances; uncaught, the run answers `503-24` |
| `ProjectServiceQuotaError` | The project runs its `services` quota or reserves its `serviceMemoryBytes` quota on this node; uncaught, the run answers `503-25` |
| `Error: resources: service 'x' is busy` | `maxPendingCalls` calls are waiting or running |
| `Error: resources: service call timed out` | The call took longer than `callTimeoutMs` or the caller's deadline |
| `Error: resources: service 'x' failed to start: ...` | Its top level or `start()` threw or timed out, now or less than `serviceRestartBackoffMs` ago |
| `Error: resources: service 'x' failed: ...` | A turn broke a budget and the instance failed |
| `Error: resources: service 'x' stopped` | The instance was retired before the call finished |
| `TypeError: resources: the arguments of x.f cannot be sent to the service` | An argument can't be converted to EJSON, such as a cycle |
| `TypeError: the result cannot be sent back: ...` | The service's result can't be converted to EJSON |
| `Error: resources is not available here` | A before trigger or a script operator |
| `TypeError: resources.instantiate is available only in tests` | `instantiate` outside a `RUN_SCRIPT` |

An error the service's own function throws keeps its name and message.

### The `db` module

`db` reads and writes the run's project. It has no DDL, no index management and no user operations; a migration is a
client creating collections and indexes over the wire and calling a script for the data.

| Method | Returns |
|---|---|
| `db.findById(project, collection, id)` | the document, or `null` |
| `db.aggregate(project, collection, pipeline)` | an array of rows, `[]` when nothing matches |
| `db.cursor(project, collection, pipeline, options)` | an iterator over the rows, one batch at a time |
| `db.save(project, collection, document)` | the stored document (insert or overwrite) |
| `db.insert(project, collection, document)` | the stored document; throws if the `_id` exists |
| `db.bulkSave(project, collection, documents)` | `{insertedIds, updatedIds}` |
| `db.bulkInsert(project, collection, documents)` | the same, `updatedIds` empty; throws and writes nothing if any `_id` exists |
| `db.updateWhere(project, collection, condition, fields)` | how many documents it updated |
| `db.update(project, collection, condition, {set, unset})` | how many documents it updated |
| `db.updateById(project, collection, id, {set, unset})` | `true`, or `false` when the document doesn't exist |
| `db.delete(project, collection, id)` | nothing; deleting a missing id does nothing |
| `db.deleteWhere(project, collection, condition)` | how many documents it deleted |
| `db.listCollections(project)` | the collection names |
| `db.listProjects()` | the project names the run can see |
| `db.transaction(fn)` | what `fn` returns |
| `db.name` | the run's project |

A `pipeline` and a `condition` are written exactly as on the wire, so every filter operator works, including the
[pattern and word search](protocol.md#pattern-and-word-search) of `REGEX` and `TEXT`:
`db.aggregate(db.name, "users", [{type: "FILTER", operator: {fieldOperatorType: "TEXT", field: "name", value: "ann", prefix: true}}])`.

Every failure throws a catchable `Error`: a denied request, a schema violation, a document too large, an unknown
collection (`404-11`, for reads too). Only real absence is a value: `findById` answers `null`, `aggregate` answers
`[]`, `updateById` answers `false`, and `update`, `updateWhere` or `deleteWhere` matching nothing answer `0`. A missing or wrongly typed argument is a
`TypeError`, and nothing is coerced: `db.findById(db.name, "c", 5)` throws instead of looking up the id `"5"`.

```js
import db from "db";
import args from "args";
try {
    db.insert(db.name, "accounts", { _id: args.accountId, plan: "free" });
} catch (e) {
    return "taken";
}
return "created";
```

`updateWhere` and `deleteWhere` take a `FILTER` operator as the condition, the same thing an `aggregate` `FILTER` step
takes. `updateWhere` merges the top-level fields of `fields` into every match and keeps the rest of each document.
Both are the wire [`SAVE`](protocol.md#save-insert-or-update) and [`DELETE`](protocol.md#delete) with a `condition`:
all or nothing, refused past `updateMaxMatches` or `deleteMaxMatches`, and before triggers run for every match.
`updateWhere` also refuses an empty `fields` or one that names `_id`.

```js
import db from "db";
const now = Date.now();
const expired = db.updateWhere(db.name, "sessions",
    { fieldOperatorType: "SMALLER_THAN", field: "expiresAt", value: now },
    { state: "expired" });
const purged = db.deleteWhere(db.name, "sessions",
    { fieldOperatorType: "SMALLER_THAN", field: "expiresAt", value: now - 86400000 });
return { expired, purged };
```

`update` and `updateById` change single fields, with the `set` and `unset` of the wire
[`SAVE`](protocol.md#save-insert-or-update). A field can be computed from the stored document, and the server reads and
writes it in one step, so a counter needs no transaction:

```js
import db from "db";
import args from "args";
const inStock = { conjunctionType: "AND", operators: [
    { fieldOperatorType: "EQUALS", field: "_id", value: args.productId },
    { fieldOperatorType: "GREATER_THAN", field: "stock", value: 0 }] };
const taken = db.update(db.name, "products", inStock,
    { set: [{ field: "stock", operator: { type: "SUBTRACT", operands: ["stock", 1] } }] });
return taken === 1 ? "reserved" : "sold out";
```

`db.cursor` reads a collection bigger than the memory budget. Each batch is an ordinary aggregate with `SKIP` and
`LIMIT` added, so only one batch counts against `scriptMaxMemoryBytes`. `options.batchSize` defaults to
`scriptCursorBatchSize` (500) and can't go past `scriptCursorMaxBatchSize`. If the pipeline doesn't end in a sort, the
cursor sorts by `_id` so pages don't overlap. It is not a snapshot: a write between two batches can show a document
twice or not at all. Nothing stays open on the server, so you can stop iterating at any point.

```js
import db from "db";
let total = 0;
for (const order of db.cursor(db.name, "orders",
        [{ type: "SORT", field: "_id", ascending: true }], { batchSize: 500 })) {
    total += order.amount;
}
return total;
```

`db.transaction(fn)` runs `fn` in a transaction, committing when it returns and rolling back when it throws. A
transaction holds the write lock of every collection it writes to, so `fn` can't suspend: an async function, a
generator or a returned promise is a `TypeError`. A timeout or a cancellation still rolls back. Inside a transaction
`listCollections` throws (`409-6`). A trigger can't open one, because its run is already a transaction; a schedule can.

```js
import db from "db";
import args from "args";
return db.transaction(() => {
    const from = db.findById(db.name, "accounts", args.from);
    const to = db.findById(db.name, "accounts", args.to);
    if (from.balance < args.amount) {
        throw new Error("not enough funds");
    }
    db.save(db.name, "accounts", { ...from, balance: from.balance - args.amount });
    db.save(db.name, "accounts", { ...to, balance: to.balance + args.amount });
    return "done";
});
```

### The `fs` module

`fs` reads and writes the run's own [project files](files.md), as the user the run runs as: the same requests a client
sends, with the same `READ`/`READ_WRITE` grants, quotas, versions and replication. `import fs from "fs"` (or
`"node:fs"`) gives the Node-shaped module; `fs.promises` and `import fsp from "fs/promises"` are one object. A run with
no project (an unscoped `RUN_SCRIPT`), a before trigger and a script operator get `Error: File access is not
available here`, since the last two hold locks.

```js
import fs from "fs";
import path from "path";
import args from "args";
const report = path.join("/reports", `${args.day}.csv`);
fs.mkdirSync(path.dirname(report), { recursive: true });
fs.writeFileSync(report, args.rows.join("\n"));
return fs.readdirSync("/reports");
```

| Function | Notes |
|---|---|
| `readFileSync(path, options)` | a `Buffer`, or a string when an `encoding` is given; flag `r` only |
| `writeFileSync(path, data, options)`, `appendFileSync` | `data` a string, a `Buffer`, any typed array or a `DataView`; flags `w`, `wx`, `a`, `ax` (anything else is `EINVAL`); parent directories are not created |
| `existsSync(path)` | `false` on any error, as in Node |
| `statSync(path, options)`, `lstatSync` | a `Stats` with `isFile()`, `isDirectory()`, `size`, `mtimeMs`, `mtime` (and the `a`/`c`/`birth` twins), `mode` `0o100644` or `0o40755`; `throwIfNoEntry: false` answers `undefined` |
| `readdirSync(path, options)` | names in the listing's order; `recursive` gives paths relative to `path`, `withFileTypes` gives `Dirent`s (`name`, `parentPath`, `isFile()`, `isDirectory()`) |
| `mkdirSync(path, options)` | `recursive` returns the first directory it created, or `undefined` |
| `rmSync(path, options)` | a directory needs `recursive`; `force` ignores a missing path |
| `rmdirSync(path, options)`, `unlinkSync(path)` | a directory, a file |
| `renameSync(from, to)` | replaces an existing file at `to` |
| `copyFileSync(src, dest, mode)` | a read and a write; `fs.constants.COPYFILE_EXCL` refuses an existing `dest` |
| `accessSync(path, mode)` | `F_OK`, `R_OK`, `W_OK` check the path and the caller's grants; `X_OK` passes for directories only |

Each also comes as `fs.promises.x` (a promise that is already settled when it returns) and as `fs.x(..., callback)`
(the callback runs on a later turn of the event loop with `(err)` or `(null, value)`). Every call is one synchronous
request underneath; nothing runs in parallel. File descriptors, `watch`, `chmod`, `chown`, `utimes`, links,
`realpath`, `mkdtemp` and `cp` throw `Error: fs.<name> is not supported` (code `ENOSYS`).

`fs.createReadStream(path, options)` and `fs.createWriteStream(path, options)` give [`node:stream`](#streams) objects.
A read stream reads the file with one `readFile` (the windowed, version-checked read above) and then hands it out in
`highWaterMark` chunks (64 KiB by default), honouring `start`, `end` and `encoding`; it emits `open` (with a `null` file
descriptor) and `ready`. A write stream collects what is written and writes the file once, on `end()`, with
`flags` `w` (the default), `wx`, `a` or `ax`: a reader never sees half of it, exactly like `writeFileSync`.
`bytesRead`, `bytesWritten` and `path` are set as in Node.

`/` is the project root. A script has no working directory, so a relative path resolves against `/`, and `..` stops at
`/` (`/a/../b` is `/b`, `/../x` is `/x`): a path can't name anything outside the project. Names follow the
[file path rules](files.md#paths-and-names); a name they refuse is `EINVAL`.

A failure throws an `Error` shaped like Node's: `code`, `errno`, `syscall`, `path` (and `dest` for a rename or a
copy), and the message `ENOENT: no such file or directory, open '/x'`. It is catchable with `try`/`catch` and
`.catch`.

| Server answer | `code` |
|---|---|
| `404-14` | `ENOENT` |
| `409-20`, `409-11` (a sibling that differs only by case) | `EEXIST` |
| `409-21` | `EISDIR` for `open`, `unlink`, `copyfile`, `rm` and `rename`; `ENOTDIR` otherwise |
| `409-22` | `ENOTEMPTY` |
| `409-23`, or a file that kept changing while it was read | `EBUSY` |
| `413-2`, or `data` bigger than `filesMaxFileBytes` (refused before anything is sent) | `EFBIG` |
| `413-3` | `ENOSPC` |
| `400-1`, `400-51`, `400-52` | `EINVAL` |
| `403-1`, or a user who doesn't exist | `EACCES` |
| `409-6` (a write inside `db.transaction`) | `EPERM` |
| anything else (`500-*`, cluster `503-*`) | `EIO`, with the MPP `code` and message on `cause` |

A read asks `filesMaxReadBytes` at a time and checks the file's version stays the same between windows; if it moves it
starts over, three times at most, then throws `EBUSY`. Each window is charged to `scriptMaxMemoryBytes` before the next
is asked for, so a read past the budget stops the run like any other allocation. A write bigger than one request
(`maxRequestBytes`) goes up in chunks to a hidden sibling (`.name.upload-xxxxxxxx`) and is then moved over the target,
so a reader never sees half of it; a chunk that fails deletes the sibling.

File access isn't transactional. Inside `db.transaction` the reads work and the writes throw `EPERM`, as `409-6` does
on the wire. A trigger retry or a replayed procedure repeats its writes, so write idempotently: `writeFileSync`
(replace), or `{ flag: "wx" }` with `EEXIST` handled.

### `Buffer` and `path`

`Buffer` is a global, and also `import { Buffer } from "buffer"` (or `"node:buffer"`, which also has `constants`,
`kMaxLength` and `kStringMaxLength`). It is a `Uint8Array` subclass, so every typed-array method works on it and
`instanceof Uint8Array` holds.

| Area | Supported |
|---|---|
| Making one | `Buffer.from(string, encoding)`, `from(array)`, `from(arrayBuffer, offset, length)` (shares its memory), `from(buffer)`, `from({ type: "Buffer", data })`, `alloc(size, fill, encoding)`, `allocUnsafe`, `allocUnsafeSlow` (both zero-filled), `concat(list, totalLength)`, `new Buffer(x)` |
| Statics | `byteLength`, `isBuffer`, `isEncoding`, `compare`, `of` and `poolSize` |
| Instances | `toString(encoding, start, end)`, `toJSON`, `equals`, `compare`, `slice` and `subarray` (shared views, as in Node), `copy`, `fill`, `write`, `indexOf`, `lastIndexOf`, `includes` |
| Numbers | `read`/`write` `UInt8`, `Int8`, `UInt16`, `Int16`, `UInt32`, `Int32`, `Float`, `Double`, `BigInt64`, `BigUInt64` in `LE` and `BE`, the variable-width `UIntLE`/`UIntBE`/`IntLE`/`IntBE`, and the lower-case `Uint` aliases |
| Encodings | `utf8` (`utf-8`), `base64`, `base64url`, `hex`, `latin1` (`binary`), `ascii`, `utf16le` (`ucs2`) |

Decoding follows Node: invalid UTF-8 becomes U+FFFD, a lone surrogate encodes as U+FFFD, base64 skips characters it
doesn't know, hex stops at the first bad pair, and `utf16le` drops an odd last byte. Errors carry Node's codes
(`ERR_UNKNOWN_ENCODING`, `ERR_OUT_OF_RANGE`, `ERR_BUFFER_OUT_OF_BOUNDS`, `ERR_INVALID_ARG_TYPE`). A `Buffer` counts
against `scriptMaxMemoryBytes` like any typed array, and `Buffer.from` of an array or an array-like also against
`scriptMaxArrayLength`. `buffer.transcode` and `Blob` throw.

`path` is `import path from "path"` (also `"node:path"`, `"path/posix"`, `"node:path/posix"`): `join`, `resolve`,
`normalize`, `basename`, `dirname`, `extname`, `parse`, `format`, `isAbsolute`, `relative`, `toNamespacedPath`, `sep`
(`/`), `delimiter` (`:`) and `posix`. It is Node's POSIX path, with `/` as the working directory: `path.resolve()` is
`/`, and `path.join` output feeds `fs` unchanged. `path.win32` doesn't exist.

### The `net` module

`import net from "net"` opens TCP connections, so a script can speak any wire protocol: Postgres, MySQL, Redis, SMTP,
LDAP or a service of your own. Bytes go in and out through `Buffer`s and `Uint8Array`s.

```js
import net from "net";

const conn = await net.connect({ host: "pg.example.com", port: 5432 });
const sslRequest = Buffer.alloc(8);
sslRequest.writeInt32BE(8, 0);
sslRequest.writeInt32BE(80877103, 4);
await conn.write(sslRequest);
const answer = Buffer.alloc(1);
await conn.read(answer);
if (answer.toString() === "S") {
    await conn.startTls({ ca: caPem });
}
conn.close();
```

| Call | Answers |
|---|---|
| `net.connect({ host, port, tls?, serverName?, ca?, cert?, key?, rejectUnauthorized? })` | a socket; `tls: true` handshakes right after connecting, with the same options as `startTls` |
| `socket.read(buffer)` | the number of bytes read into the `Buffer`/`Uint8Array`, or `null` at the end of the stream |
| `socket.write(data)` | the number of bytes written; `data` is a `Buffer`, a `Uint8Array` or a string (UTF-8) |
| `socket.startTls({ serverName?, ca?, cert?, key?, rejectUnauthorized? })` | nothing, once the live connection is upgraded to TLS |
| `socket.close()` | nothing; closing twice is fine, and `using conn = await net.connect(...)` closes it at the block's end |

`socket.host`, `socket.port` and `socket.tls` are read-only. `serverName` defaults to the connect host and is both the
SNI name and the name checked against the certificate. `ca` is one or more PEM certificates trusted instead of the
JDK's own store, for a private CA or a self-signed server. `cert` and `key` are the client certificate (PEM, the chain
in order) and its private key (unencrypted PEM: `PRIVATE KEY`, `RSA PRIVATE KEY` or `EC PRIVATE KEY`). They are given
together, and they are sent whenever the server asks for a client certificate, for Postgres or MySQL certificate logins,
Kafka with mutual TLS and the like. A key that doesn't belong to the first certificate fails the connection before
anything is sent, with the reason in the server log. `rejectUnauthorized: false` skips the certificate check altogether. With TLS 1.3 a
server that refuses the client certificate does so after the handshake, so the refusal shows on the first read or
write instead of on `startTls`. One read and one write may be pending at once on a socket; a second read, or a `startTls` while either is
pending, rejects.

Which hosts a script may reach is `scriptNetAllowlist`: `host:port`, `host:*`, `*.example.com:port`, `*:port`,
`[::1]:port`, or `*` for every public host and port, which is the shipped default and is warned about at every
startup. Loopback, private, link-local, CGNAT and unique-local addresses are refused, even through a DNS name, unless
the exact host is listed. The socket connects to the address that was checked, so DNS can't move it in between.

Every failure is an `Error` whose message says which, and no more: `net: host not allowed`, `net: connect failed`
(refused, unreachable and unresolvable alike, so a script can't scan ports; the cause is in the server log),
`net: connect timed out`, `net: read timed out` (the socket is then closed), `net: tls handshake failed`,
`net: connection closed`, `net: too many sockets`, `net: byte budget exceeded` and `net is not available here`. Bad
arguments are `TypeError`s.

A run may hold `maxSocketsPerRun` sockets at once and move `scriptNetMaxBytes` in total, reads and writes together.
Every socket belongs to its run: when the run ends, however it ends (returned, threw, timed out, cancelled), the sockets
it left open are closed. Nothing is pooled between runs, so each call opens its own connections, unless it goes
through a [service](#services) that keeps a pool.

`net` is available where `fetch` is. In a before trigger or a script operator `import net from "net"` still works,
so a shared module loads there, but `net.connect` rejects with `net is not available here`.

### The `zlib` module

`import zlib from "zlib"` (also `"node:zlib"`, and named imports) compresses and decompresses in memory, with Node's
synchronous function names. Every function takes a string (UTF-8), a `Buffer` or other typed array, a `DataView` or an
`ArrayBuffer`, and answers a `Buffer`.

| Call | Does |
|---|---|
| `zlib.gzipSync(data, { level? })` / `zlib.gunzipSync(data, { maxOutputLength? })` | gzip; `gunzipSync` reads concatenated members as one stream |
| `zlib.deflateSync(data, { level? })` / `zlib.inflateSync(data, { maxOutputLength? })` | deflate inside the zlib wrapper (RFC 1950), what HTTP's `deflate` and most protocols mean |
| `zlib.deflateRawSync(data, { level? })` / `zlib.inflateRawSync(data, { maxOutputLength? })` | bare deflate (RFC 1951), as in zip entries |
| `zlib.unzipSync(data, { maxOutputLength? })` | gzip or zlib, told apart by the first two bytes |
| `zlib.gzip(data, options?, callback)` and the other names without `Sync` | the same work, with Node's callback on a later turn |
| `zlib.createGzip()`, `createGunzip`, `createDeflate`, `createInflate`, `createDeflateRaw`, `createInflateRaw`, `createUnzip` (and `zlib.Gzip()` and so on) | a [`node:stream`](#streams) `Transform` that compresses or decompresses as data flows through; the compressing ones take `level` (-1 to 9, a `RangeError` outside it), `bytesWritten` counts the input bytes taken in, and a corrupt input errors it with code `Z_DATA_ERROR` |
| `zlib.crc32(data, value?)` | the CRC-32 as an unsigned number; `value` continues a running checksum |

`level` is 0 (stored) to 9 (smallest), `-1` by default; `zlib.constants` has `Z_NO_COMPRESSION`, `Z_BEST_SPEED`,
`Z_BEST_COMPRESSION` and `Z_DEFAULT_COMPRESSION`. Decompressed bytes count against `scriptMaxMemoryBytes` as they are
produced, so a small input that inflates to gigabytes stops at the budget; `maxOutputLength` stops it earlier with a
`RangeError`. Data that isn't in the format throws an `Error` with `code` `Z_DATA_ERROR` (`zlib: incorrect header
check`, `zlib: Not in GZIP format`, `zlib: Corrupt GZIP trailer`...), and input that ends too early `Z_BUF_ERROR`
(`zlib: unexpected end of file`). Bad arguments are `TypeError`s or `RangeError`s.

Brotli, zstd, LZ4 and Snappy are not offered: the JDK has none of them and the server takes no dependencies.

### `events`, `util`, `url`, `querystring` and `crypto`

These five Node modules are written in JavaScript, ship inside the jar and import like any built-in module, by their
bare name or with `node:` (`import EventEmitter, { once } from "events"`, `import { inspect } from "node:util"`). Each
run gets its own instances, so state set on one (`EventEmitter.defaultMaxListeners`) doesn't reach the next run. They
follow Node 26, and their outputs were checked against it, `util.inspect`'s layout included.

| Module | Has |
|---|---|
| `events` | `EventEmitter` (the default export) with `on`, `once`, `prependListener`, `off`, `removeAllListeners`, `listeners`, `rawListeners`, `listenerCount`, `eventNames` and the max-listeners warning; an `error` event with no listener throws it. Statics `once(emitter, name)` (a promise), `on(emitter, name)` (an async iterator), `errorMonitor`, `getEventListeners`, `setMaxListeners`, `defaultMaxListeners` |
| `util` | `inspect` (depth, `showHidden`, `showProxy`, `compact`, `breakLength`, `sorted`, circular `<ref *n>`, `inspect.custom`), `format` and `formatWithOptions` (`%s %d %i %f %j %o %O %c %%`), `promisify` (with `promisify.custom`), `callbackify`, `deprecate`, `inherits`, `isDeepStrictEqual`, `types.*`, `debuglog`, `stripVTControlCharacters`, `TextEncoder`, `TextDecoder` and the legacy `is*` checks |
| `url` | `parse` (with the query parsed or not), `format`, `resolve`, `resolveObject`, `fileURLToPath`, `pathToFileURL`, `urlToHttpOptions`, `domainToASCII`, `domainToUnicode`, and `URL` and `URLSearchParams` |
| `querystring` | `parse`/`decode` (repeated keys become arrays, `maxKeys`), `stringify`/`encode`, `escape`, `unescape`, `unescapeBuffer` (a `Buffer` of the decoded bytes) |
| `crypto` | `createHash`, `createHmac`, `hash`, `randomBytes`, `randomFill(Sync)`, `randomInt`, `randomUUID`, `timingSafeEqual`, `pbkdf2(Sync)`, `scrypt(Sync)`, `hkdf(Sync)`, `createCipheriv`/`createDecipheriv`, `sign`/`verify`, `createSign`/`createVerify`, `publicEncrypt`/`privateDecrypt`, `diffieHellman`, `createPublicKey`/`createPrivateKey`/`createSecretKey`, `KeyObject` (with `KeyObject.from(cryptoKey)`), `generateKeyPair(Sync)`, `generateKey(Sync)`, `getHashes`, `getCiphers`, `getCurves`, `constants`, and `webcrypto`/`subtle` (the global [`crypto.subtle`](#web-crypto-cryptosubtle)) |

`crypto` covers what JWT, session and password-hashing libraries use:

- Digests: MD5, SHA-1, the SHA-2 family (`sha512-256` included) and SHA-3. Node's `RSA-` aliases (`RSA-SHA256`) work.
- Ciphers: `aes-128/192/256` in `cbc`, `ctr`, `ecb` and `gcm`, and `chacha20-poly1305`, with `setAAD`, `setAuthTag`,
  `getAuthTag` and `setAutoPadding`.
- Keys: RSA, RSA-PSS, EC (`prime256v1`, `secp384r1`, `secp521r1`), Ed25519 and X25519. They are read from PEM
  (`PUBLIC KEY`, `PRIVATE KEY`, `RSA PRIVATE KEY`, `RSA PUBLIC KEY`, `EC PRIVATE KEY`, `CERTIFICATE`), from DER
  (`spki`, `pkcs8`, `pkcs1`, `sec1`) or from a JWK, and exported as PEM or DER (`spki`, `pkcs8`) or as a JWK. A public
  key can be taken from a private one.
- Signatures: ECDSA in DER or `ieee-p1363`, and RSA-PSS with `saltLength`. On verify, the default
  `RSA_PSS_SALTLEN_AUTO` reads the salt length from the signature.

Callback forms run the work at once, so a bad argument throws as in Node, and call back on a later turn of the event
loop.

Left out:

- Encrypted private keys (a `passphrase` or `cipher`), and PKCS#1 and SEC1 export.
- `createECDH` and `createDiffieHellman`, and `X509Certificate`.
- The stream interfaces of `Hash`, `Cipher` and `Sign`; `update`/`digest` and `update`/`final` do the same work.
- Errors carry Node's `code`, but not OpenSSL's `reason` and `library` fields.

`scrypt` charges its working memory (`128 * N * r` bytes) to `scriptMaxMemoryBytes` while it runs. Node's defaults,
`N` 16384 and `r` 8, need 16 MiB. `maxmem` defaults to 32 MiB, as in Node. RSA key generation takes 1024 to 4096-bit
moduli. Every hash, cipher, KDF and signature is charged against the instruction budget and the deadline.

### `assert` and `test`

`assert` (`node:assert`, `assert/strict`, `node:assert/strict`) and `test` (`node:test`) are written in JavaScript and
ship in the jar like the modules above. They follow Node 26, and their messages were checked against it, the
`+ actual - expected` diff included.

| Module | Has |
|---|---|
| `assert` | The callable `assert` (= `ok`), `ok`, `equal`, `notEqual`, `strictEqual`, `notStrictEqual`, `deepEqual`, `notDeepEqual`, `deepStrictEqual`, `notDeepStrictEqual`, `partialDeepStrictEqual`, `throws`, `doesNotThrow`, `rejects`, `doesNotReject`, `match`, `doesNotMatch`, `fail`, `ifError`, `AssertionError` and `strict` (the loose names bound to the strict ones). A message can be a string with `%` substitutions, a function of `(actual, expected)` or an `Error`, which is thrown as is |
| `test` | `test` (also the default export), `it`, `describe`, `suite`, `before`, `after`, `beforeEach`, `afterEach` and `mock`, with `.skip`, `.todo` and `.only` and the `skip`, `todo`, `only` and `timeout` options. A test gets a context `t` with `name`, `fullName`, `filePath`, `signal`, `skip()`, `todo()`, `diagnostic()`, `test()` for subtests, its own hooks, `t.mock` and `t.assert`. A test function with a second parameter is callback style (`done`) |
| `mock` | `mock.fn(original?, implementation?, { times })` with `mock.calls`, `callCount()`, `mockImplementation`, `mockImplementationOnce`, `resetCalls` and `restore`; `mock.method`, `mock.getter` and `mock.setter`; `mock.reset()` and `mock.restoreAll()`; and three MPP additions, `mock.fetch(handler)`, `mock.net(handler)` and [`mock.resource(name, value)`](#testing-code-that-uses-resources) |

Deep equality compares `Geo`, `Vector`, `DbDateTime` and `DbTime` by value, in `assert` and in
`util.isDeepStrictEqual` alike, and `util.inspect` shows them as `[Geo: #geo(1.0,2.0)]`.

**Where tests run.** A test file is an ordinary `RUN_SCRIPT`. When the script registers at least one test, the run
executes them after the script's body (top-level tests one after another, as Node does) and the run's result is the
report below; the file's own `return` or `export` is ignored. Elsewhere (`CALL_PROCEDURE`, triggers, schedules,
entrypoints, middlewares) `import "test"` still loads, so a library that imports it keeps working, but `test()`,
`describe()`, the hooks, `mock.fetch`, `mock.net` and `mock.resource` throw `Error: tests run only from RUN_SCRIPT`. `assert` and
`mock.fn` work everywhere.

```js
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { quote } from "procedures/pricing";

describe("pricing", () => {
    it("asks the rates service", async (t) => {
        t.mock.fetch((request) => Response.json({ rate: 0.9 }));
        assert.equal(await quote(100), 90);
    });
});
```

**The report.** `tests` lists every test that ran or was skipped, in the order they started:

```json
{
  "tests": [
    {
      "name": "asks the rates service", "path": ["pricing", "asks the rates service"], "status": "failed",
      "line": 7, "durationMs": 3, "logRange": [2, 5],
      "error": { "name": "AssertionError", "code": "ERR_ASSERTION", "operator": "strictEqual",
                 "message": "Expected values to be strictly equal:\n\n95 !== 90\n", "actual": "95", "expected": "90",
                 "stack": "AssertionError [ERR_ASSERTION]: ...\n    at <anonymous> (main:9:16)" }
    }
  ],
  "summary": { "passed": 0, "failed": 1, "skipped": 0, "todo": 0, "cancelled": 0, "durationMs": 41 },
  "logLinesEmitted": 7
}
```

- `status` is `passed`, `failed`, `skipped`, `todo` (it runs, but a failure doesn't count) or `cancelled` (its suite's
  `before` hook failed). A suite whose callback throws or whose `before`/`after` hook fails gets an entry of its own,
  `failed`. A test whose subtests failed fails with `1 subtest failed`.
- `line` is where the test was registered, so tests generated in a loop share it. `reason` carries the skip or todo
  message.
- `actual` and `expected` are `util.inspect` strings, present when the error carries them. Every error field is cut at
  `scriptMaxLogLineChars`.
- `logRange` is the range `[first, end)` of console lines the test printed (its `beforeEach` and `afterEach` hooks
  included), counted over the whole run. The run returns only the newest `scriptMaxLogLines` lines, so the first
  returned line is number `logLinesEmitted - logs.length`; a range below it fell out of the kept window.
- `args.testNamePatterns`, an array of regular expressions, selects tests by their full name (the path joined with
  ` > `), like Node's `--test-name-pattern`. A matching suite runs all its tests, the hooks of a selected test's suites
  still run, and tests that weren't selected are left out of the report. `only` works inside a file, as with Node's
  `--test-only`: when anything is marked `only`, the rest is reported `skipped` with `'only' option not set`.
- A test's `timeout` fails it with `test timed out after <n>ms` and aborts `t.signal`. Its timer keeps running while
  the run is paused at a breakpoint, so a long pause can fail a test that has a `timeout`.

**Doubles.** Named imports are bound once, when a module is imported, so replacing `net.connect` with `mock.method`
would not reach a procedure that already did `import { connect } from "net"`. `mock.fetch` and `mock.net` answer at
the platform instead, so they reach every `fetch` and every socket of the run, in the test file, in the procedures it
imports and in shared modules. Each returns a handle with `restore()`; `t.mock` restores what it installed when its test
ends, and the newest install wins until it is restored.

- `mock.fetch(handler)` calls `handler(request)` with the `Request` the call would have sent and resolves with its
  answer: a `Response`, a promise of one, or a plain `{ status, statusText, headers, body }` object (an object `body` becomes
  JSON). `undefined` rejects with `fetch: no double answered GET https://api.example.com/x`; any other answer is a
  `TypeError`. A bad argument still rejects with the usual `TypeError`, and `signal` still aborts.
- `mock.net(handler)` calls `handler(peer, { host, port, tls })` for each `connect`. `peer` is the other end of an
  in-memory socket with the same `read`, `write` and `close`, so the handler plays the server. Answering `false`
  rejects the connect with `net: no double answered pg.example.com:5432`. `tls: true` and `startTls()` succeed without
  a handshake and set `socket.tls`. The client end counts against `maxSocketsPerRun` and `scriptNetMaxBytes` and
  times out after `scriptNetReadTimeoutMs`, like a real socket, and both ends are closed when the tests finish.
- A double never touches the network, so it works with `scriptFetchEnabled=false` or `scriptNetEnabled=false` and
  doesn't consult the allowlists. While one is installed, a request it doesn't answer fails instead of going out.

**Isolation.** Tests run against the project's real data, and there is no rollback: `db.transaction` takes only a
synchronous function, and tests are async. Run them against a development server or a project kept for tests, and
seed and clean up in `before` and `after` hooks.

**Left out:** `assert.CallTracker` (deprecated in Node), the `assert.Assert` class, `mock.module`, `mock.timers`,
snapshots, coverage, reporters, `run()` and test concurrency. `assert.ok(value)` without a message says
`false == true` instead of quoting the expression, since the engine doesn't keep the script's text.

#### Running tests in CI

The jar can deploy a project and run its tests by itself, so a pipeline needs only the jar or the Docker image.

`java -jar mpp.jar --push <mirror directory> --project <name> [--with-shared]` deploys a directory laid out like a VS
Code mirror (`procedures/`, `resources/`, `collections/`, `files/`, `data/` and the rest), creating the project and its
collections when they are missing. Definitions go in dependency order: shared modules, procedures, then each service's
`.js` and each resource's `.json`, so a service can import a procedure, then the triggers, schedules and the rest. A
secret's value is never in the mirror, so set it with `SAVE_RESOURCE` before the first push that needs it. It writes over what is there and never deletes; `tests/` and `.mpp/` are never sent. A definition
whose `name` (or a document whose `_id`) disagrees with its file name, or that has a field the layout doesn't know,
stops the push before anything is sent. The first write the server refuses stops it with the file's path and exit
`1`. `--with-shared` also saves `shared/*.js` as shared modules (admin only), adding the project to each module's list.

`java -jar mpp.jar --test [paths...] --project <name> [--test-name-pattern <regex>]... [--junit <file>]` runs every
`*.test.js` under the paths (default `tests`; a file is taken as is), one `RUN_SCRIPT` per file, one file at a time. It
prints `PASS`, `FAIL`, `SKIP` and `TODO` per test, with the assertion diff and that test's logs under a failure. It
exits `1` when a test failed or was cancelled, when a file couldn't run (a syntax error, a top-level throw, `408`,
`403`) or when no test file was found. `--test-name-pattern` becomes `args.testNamePatterns`. `--junit` writes a JUnit
XML report, one `testsuite` per file. With `GITHUB_ACTIONS=true` (GitHub sets it) each failure is also printed as an
`::error file=...,line=...,title=...::` annotation, which GitHub shows on the pull request when the paths are relative
to the repository.

A GitHub job, with the mirror in the repository's `shop/` directory:

```yaml
- uses: actions/checkout@v4
- run: |
    printf 'defaultAdminPassword=%s\n' "$MPP_PASSWORD" > ci.cfg
    docker run -d --name mpp -p 8989:8989 -v "$PWD/ci.cfg:/app/mpp.cfg:ro" -v "$PWD:/work" mpp
    until docker exec mpp java -jar /app/app.jar --health; do sleep 1; done
- run: docker exec -e MPP_PASSWORD mpp java -jar /app/app.jar --push /work/shop --project shop --with-shared
- run: docker exec -w /work -e MPP_PASSWORD -e GITHUB_ACTIONS mpp java -jar /app/app.jar --test shop/tests --project shop --junit junit.xml
```

Each pipeline run starts from an empty server, so the tests' data never leaks between runs. `junit.xml` lands in the
checkout, where a test-report action can pick it up.

### Web APIs

These globals behave as in browsers and Node, so code written against them ports unchanged.

| Global | What it gives |
|---|---|
| `TextEncoder` | `encode(string)` → a UTF-8 `Uint8Array` (a lone surrogate becomes U+FFFD), `encodeInto(string, uint8Array)` → `{ read, written }` |
| `TextDecoder` | `new TextDecoder(label?, { fatal?, ignoreBOM? })`, `decode(bytes?, { stream? })`; labels for UTF-8, UTF-16LE/BE and windows-1252 (`latin1`, `ascii` and their aliases); `fatal` throws a `TypeError` on bad bytes, otherwise they become U+FFFD; `stream: true` keeps a character split across chunks |
| `atob`, `btoa` | base64 of a binary string; `atob` is forgiving about whitespace and missing padding; anything else throws an error named `InvalidCharacterError` |
| `URL` | the URL Standard parser: `new URL(input, base?)`, `href`, `origin`, `protocol`, `username`, `password`, `host`, `hostname`, `port`, `pathname`, `search`, `searchParams`, `hash` (all settable but `origin` and `searchParams`), `toString()`, `toJSON()`, `URL.canParse()`, `URL.parse()`; an unparseable URL throws `TypeError: Invalid URL` |
| `URLSearchParams` | from a query string, a record or a list of pairs; `append`, `delete(name, value?)`, `get`, `getAll`, `has(name, value?)`, `set`, `sort`, `size`, `forEach`, `keys`, `values`, `entries`, `for...of`, `toString()` (form encoding, a space as `+`); a URL's `searchParams` and its `search` stay in step |
| `Blob` | `new Blob(parts?, { type? })` from strings (UTF-8), buffers and other blobs; `size`, `type`, `slice(start?, end?, type?)`, `text()`, `arrayBuffer()`, `bytes()` |
| `File` | a `Blob` with `name` and `lastModified`: `new File(parts, name, { type?, lastModified? })` |
| `FormData` | `append(name, value, filename?)`, `set`, `get`, `getAll`, `has`, `delete`, `forEach`, `keys`, `values`, `entries`, `for...of`; a `Blob` value becomes a `File` named `blob` unless a filename is given |
| `Headers` | from a record, a list of pairs or another `Headers`; `append`, `delete`, `get` (values of a repeated name joined with `, `), `getSetCookie()`, `has`, `set`, `forEach`, `keys`, `values`, `entries`, `for...of` in name order; names are lowercased and must be HTTP tokens, values are trimmed and may hold no NUL, CR or LF |
| `Request` | `new Request(input, init?)` with `method` (uppercased when it is a standard one; `CONNECT`, `TRACE` and `TRACK` are refused), `headers`, `body`, `redirect`, `signal`; `url`, `clone()`, and the fixed `cache` (`default`), `credentials` (`same-origin`), `mode` (`cors`), `referrer` (`about:client`), `destination`, `integrity`, `keepalive` and `referrerPolicy` and the body readers below. A `GET` or `HEAD` can't have a body |
| `Response` | `new Response(body?, { status?, statusText?, headers? })`, `Response.json(data, init?)`, `Response.redirect(url, status?)`, `Response.error()`; `ok`, `status`, `statusText`, `headers`, `type`, `url`, `redirected`, `clone()`. `Request` and `Response` read their body once with `text()`, `json()`, `arrayBuffer()`, `bytes()`, `blob()` or `formData()` (form-encoded or multipart), after which `bodyUsed` is `true` and a second read rejects with a `TypeError` |
| `AbortController` | `signal` and `abort(reason?)`; the default reason is a `DOMException` named `AbortError` |
| `AbortSignal` | `aborted`, `reason`, `onabort`, `throwIfAborted()`, the `abort` event; `AbortSignal.abort(reason?)`, `AbortSignal.timeout(ms)` (aborts with a `TimeoutError`), `AbortSignal.any(signals)` |
| `EventTarget`, `Event`, `CustomEvent` | `addEventListener(type, listener, { once?, signal? })` with a function or a `{ handleEvent }` object, `removeEventListener`, `dispatchEvent`; `preventDefault()`, `defaultPrevented`, `returnValue`, `cancelBubble`, `srcElement`, the `NONE`/`CAPTURING_PHASE`/`AT_TARGET`/`BUBBLING_PHASE` constants, `stopImmediatePropagation()`, `detail`. There is no tree, so no capture or bubbling |
| `DOMException` | `new DOMException(message?, name?)` or `new DOMException(message?, { name? })`, an `Error` with `name`, `message`, the legacy `code` and the `INDEX_SIZE_ERR`...`DATA_CLONE_ERR` constants |

Every method checks its required arguments the way browsers do: `headers.append("a")`, `new URLSearchParams().get()`
or `addEventListener("x")` throws a `TypeError` naming the missing argument, an `init` that is not an object (`new
Response("a", 5)`) is a `TypeError`, and so is a listener that is neither a function nor an object.
`structuredClone` fails with a `DataCloneError` `DOMException` on a function, a symbol or a proxy, as in browsers.

`AbortSignal.timeout` does not keep a run alive on its own, as in Node: a script that returns while a timeout is still
pending finishes at once, and the timer never fires. It does fire while the script is still awaiting something.

Host names go through IDNA 2003 (`java.net.IDN`) rather than the UTS #46 mapping browsers use, which differs only for
a few non-ASCII names. Bodies are also streams: see [Streams](#streams).

`self` is `globalThis`, as in a worker, so a library that looks for the global object through `self` finds it. A name
the global object inherits from `Object.prototype`, such as a bare `toString` or `hasOwnProperty`, resolves as in
browsers and Node.

### Streams

The WHATWG Streams standard is there as globals: `ReadableStream` (default and byte streams, BYOB readers with
`min`, `tee`, `pipeTo`, `pipeThrough`, `ReadableStream.from` and async iteration with `values({ preventCancel })`),
`WritableStream`, `TransformStream`, their readers, writers and controllers, `ByteLengthQueuingStrategy` and
`CountQueuingStrategy`. They are written in JavaScript, ship inside the jar and are built the first time a run
touches one, so a run that never uses them pays nothing.

Bodies are streams: `response.body` and `request.body` are byte streams (`null` without a body), `blob.stream()` reads a
`Blob`, and a `ReadableStream` of `Uint8Array` chunks is accepted wherever a body is (`new Response(stream)`,
`new Request(url, { body: stream, duplex: "half" })`, [`fetch`](#fetch)). Reading a body through its stream makes
`bodyUsed` true, and `text()` after that rejects; `clone()` tees the stream.

`TextEncoderStream`, `TextDecoderStream` (the labels `TextDecoder` knows), `CompressionStream` and
`DecompressionStream` (`gzip`, `deflate` and `deflate-raw`) are `TransformStream`s. Decompression is charged to the
memory budget as it inflates, and corrupt, truncated or trailing input errors the stream with a `TypeError` after the
output that came before it.

`import stream from "stream"` (also `"node:stream"` and named imports) is Node's stream module, checked against Node 26:
`Readable` (flowing and paused mode, `read(n)`, `setEncoding`, `pipe`/`unpipe`, async iteration, `Readable.from`, and the
helpers `map`, `filter`, `take`, `drop`, `forEach`, `toArray`, `some`, `every`, `find` and `reduce`), `Writable`
(`cork`/`uncork`, `_writev`, `_final`), `Duplex` (with `allowHalfOpen`), `Transform`, `PassThrough`, `pipeline` (Node
streams, iterables and async-generator stages), `finished`, `addAbortSignal`, `Readable.fromWeb`/`toWeb`,
`Writable.fromWeb`/`toWeb`, `isReadable`, `isErrored`, `isDisturbed` and the default high-water marks (64 KiB, 16 in
object mode). `"stream/promises"` has `pipeline` and `finished`, and `"stream/web"` the WHATWG classes. Events fire in
Node's order; where Node uses `process.nextTick` the engine uses a microtask.

The web streams pass the web-platform-tests `streams/` suite except the tests that need what the engine does not have:
the `owning` stream type (a tentative proposal), transferable streams (`postMessage`) and `WebAssembly.Memory`
buffers. Left out: Brotli (`CompressionStream("brotli")`, the JDK has no Brotli codec), `Duplex.from`, `compose` and
`duplexPair`.

### Intl

`Intl` follows ECMA-402 for the six constructors everyday code uses. `toLocaleString` on numbers, BigInts, dates,
arrays and `Temporal` values, `toLocaleDateString`, `toLocaleTimeString` and `localeCompare` all go through them, so
they take the same `locales` and `options`.

| Constructor | What it does |
|---|---|
| `Intl.NumberFormat` | `style` `decimal`, `percent`, `currency` (`currencyDisplay`, `currencySign: "accounting"`) and `unit` (the 45 sanctioned units and any `x-per-y` pair, `unitDisplay`); `notation` `standard`, `scientific`, `engineering` and `compact` (`compactDisplay`); every digit option, `roundingMode`, `roundingIncrement`, `roundingPriority`, `trailingZeroDisplay`, `useGrouping` and `signDisplay`; `format` (numbers, BigInts and numeric strings, without losing digits), `formatToParts`, `formatRange`, `formatRangeToParts`. A numeric string may have at most 65,536 characters, the limit `BigInt("…")` has |
| `Intl.DateTimeFormat` | `dateStyle`/`timeStyle` or any mix of `weekday`, `era`, `year`, `month`, `day`, `dayPeriod`, `hour`, `minute`, `second`, `fractionalSecondDigits` and `timeZoneName`; `hour12`/`hourCycle`; `timeZone` (IANA names, case-insensitive, and offsets up to ±23:59); `format`, `formatToParts`, `formatRange`, `formatRangeToParts` for `Date` values and every `Temporal` type but `ZonedDateTime` (format that one with its own `toLocaleString`) |
| `Intl.Collator` | `usage`, `sensitivity`, `ignorePunctuation`, `numeric` and `caseFirst`; `compare` is bound, so `array.sort(collator.compare)` works |
| `Intl.PluralRules` | cardinal and ordinal `select`, `selectRange`, the digit options and `notation` |
| `Intl.RelativeTimeFormat` | `format(value, unit)` and `formatToParts`, `numeric: "auto"` (`yesterday`, `next month`) and the three styles |
| `Intl.ListFormat` | `conjunction`, `disjunction` and `unit` lists in the three styles, `format` and `formatToParts` |

`Intl.getCanonicalLocales`, `Intl.supportedValuesOf` and every constructor's `supportedLocalesOf` are there too. A
locale tag is canonicalised with the CLDR aliases (`iw` is `he`, `sh` is `sr-Latn`) and matched against the locales
the JDK ships; `-u-nu`, `-u-hc`, `-u-ca`, `-u-kn` and `-u-kf` extensions are honoured, and any numbering system with
decimal digits can be asked for (`en-u-nu-thai`). An unknown language falls back to `scriptLocale`, and an ill-formed
tag is a `RangeError`.

Most locale data comes from the JDK, which bundles CLDR 48.2. The plural rules, the relative-time and unit patterns,
grouping sizes and the tag aliases are not exposed by the JDK, so they ship with the engine in
`src/main/resources/simplejs/intl/`, taken from the same CLDR release by `test_utils/tools/gen_intl_data.py`. The
test262 `intl402` tests for these constructors all pass.

Where it differs from browsers:

- `currencyDisplay: "name"` uses the JDK's currency name as is: `12.00 US Dollar`, not `12.00 US dollars`.
- The collator has no CLDR tailorings, so `-u-co-` types (`phonebk`, `pinyin`) and the German search collation are
  not available; `collation` always resolves to `default`.
- Only the Gregorian calendar (and `iso8601`) is supported.
- `formatRange` on dates shares the year and month the way browsers do for a textual month (`Jan 3 – 5, 2019`), and
  the date when only the time differs, but does not apply CLDR's interval patterns field by field.

### Triggers

A trigger binds a procedure to the writes on a collection. An after trigger runs once the write has committed,
in the background. A before trigger runs inside the write and decides whether it happens (next section). Both
run unless the server sets `triggersEnabled=false`; the operations that save them work either way. The request
is [`SAVE_TRIGGER`](protocol.md#save_trigger).

An after trigger's procedure gets this as `args`:

```js
{ event, project, collection, id, document, triggerName, actingUser, definer, firedAt, depth }
```

`event` is `CREATED`, `UPDATED` or `DELETED`, `actingUser` is who wrote and `definer` is whose authority the run has.
`firedAt` stays the same on every retry. In `BATCH` mode there is one run for a whole `BULK_SAVE`, or one per
collection and event for a transaction, and `documents` replaces `id` and `document`.

```js
import db from "db";
import args from "args";
db.save(db.name, "audit", {
    collection: args.collection, event: args.event, id: args.id, by: args.actingUser, at: args.firedAt
});
```

A trigger runs as its definer, the user who saved it, not as the writer. Otherwise an audit trigger would fail for
exactly the low-privilege writers you most want to audit. The definer is checked every time the trigger fires: they
need script `RUN` on the project and `READ` on the collection. If they were deleted or lost those rights, the trigger
is disabled with a `disabledReason` and stays disabled until someone re-saves it, even if the rights come back. It
never falls back to the writer or to an admin.

An after trigger runs exactly once. The pending run is recorded durably before the write is acknowledged, and the run's own writes and the
removal of that record commit in one transaction, so a crash either replays the whole run or nothing. That is also why
a trigger can't call `db.transaction`. Console output, which isn't a data effect, can repeat on a replay.

- The run reads its documents when it runs, not when it was fired. Two quick writes to one id get two runs, and both see
  the later version. If the document is gone the run is skipped.
- Inside a transaction a trigger fires for the net effect once the transaction commits: several writes to one id fire
  once, and deleting a document the same transaction created fires nothing.
- A failed run is retried with a doubling backoff up to `triggerMaxAttempts`, then dead-lettered: kept for
  `triggerDeadLetteredRunRetentionMs` (at most `maxDeadLetteredRunsPerProject` per project). An error raised after the run's
  transaction committed, from a timer or a stray promise, is logged but never retried, since retrying would apply the
  writes twice. The same goes for a commit with an unknown outcome (`500-33` or `409-10`): it is dead-lettered instead
  of retried.
- A cancelled run is dropped, not retried.
- An unreadable trigger definition keeps the run pending and retries it, rather than treating it as deleted.
- Writes a trigger makes fire nothing unless `allowCascade` is on, and then only down to `triggerMaxDepth`.
- A collection holds at most `maxTriggersPerCollection` triggers (`400-32`).
- A run gets `triggerTimeoutMs` (5 s by default). A trigger that needs longer, say for a slow `fetch`, sets its own
  `timeoutMs`, up to `triggerMaxTimeoutMs`.
- Dropping a collection or project discards its pending and dead-lettered runs.

A run is a transaction: its first write takes that collection's write lock and holds it until the run commits, so every
other writer of the collection waits for the rest of the run. Call external services first and write last:

```js
import db from "db";
import args from "args";
const reply = await fetch("https://api.example.com/receipts", { method: "POST", body: JSON.stringify(args.document) });
db.save(db.name, "receipts", { _id: args.id, status: reply.status });
```

Nobody waits on an after trigger, so its failure never reaches the writer. It is logged at WARNING with the console output
and the stack, and counted in `GET_PROJECT_STATS`. Admins see pending and dead-lettered runs with
[`LIST_TRIGGER_RUNS`](protocol.md#list_trigger_runs-admin-only) and replay or discard them with
[`RESOLVE_TRIGGER_RUN`](protocol.md#resolve_trigger_run-admin-only).

There is no dry run for an after trigger. Put the logic in a procedure, test it with `CALL_PROCEDURE`, and make the
trigger a thin wrapper that imports and calls it.

### Before triggers

A trigger with `timing: "BEFORE"` runs on the writing thread, inside the collection's write lock, before the document
is written. Its procedure exports a function that gets `(document, context)`, with `context` being
`{event, project, collection, triggerName, actingUser, firedAt, id}`.

```js
export default function (document, context) {
    if (!document.customerId) {
        throw new Error("customerId is required");
    }
    if (context.event === "DELETED") {
        return;
    }
    return { ...document, total: document.qty * document.price };
}
```

Returning nothing, `null` or `true` accepts the write. A plain object replaces the document. Anything else, or a throw,
refuses the write with `400-21`. A before trigger that times out or runs out of budget refuses the write with its own
code (`408-1`, `400-11`, `400-12`), and a cancelled one with `408-2`. Every failure refuses the write.

- There is no `db` and no `fetch`, because the trigger holds a write lock while a client waits. It can still import a
  procedure for shared code.
- A replacement can't change `_id`, can't replace a delete, and is validated against the collection's schema again.
- Several before triggers on one collection run in name order, each one getting the previous one's output. The first
  refusal stops the chain.
- One interpreter serves the whole request: a `BULK_SAVE` of 10,000 documents runs the module body once and shares one
  `beforeTriggerInstructionBudget` and one `beforeTriggerTimeoutMs`. The first refusal fails the whole bulk save.
- Console output is thrown away, since a before trigger runs once per document.
  [`TEST_TRIGGER`](protocol.md#test_trigger) runs a before trigger against a document you give it, writes nothing and
  returns the console output.
- `BATCH` mode and `allowCascade` are refused, and the definer is recorded but not checked, because a before trigger
  can't touch the project.

### Who can change a bound procedure

A trigger, schedule, entrypoint or middleware looks its procedure up by name when it runs, so whoever can
change that procedure changes what runs with the definer's authority. While a binding by another user reaches a
procedure, directly or through its imports, only that definer, a project owner or an admin can save, disable or delete
it (`403-4` for everyone else). A procedure that imports by a computed name, or imports the `script` module, could reach
any procedure, so it counts as reaching all of them. Procedures nobody else has bound stay freely editable.
Only admins save shared modules, so a change to one reaches every binding that imports it with the same authority an
admin already has over the procedures those bindings run.

Only the definer, an owner or an admin can replace or delete someone else's trigger, schedule, entrypoint or middleware
(`403-5`).
Saving one always makes you its definer; no request field can name another user. A procedure an entrypoint uses can't be
deleted until the entrypoint is (`400-46`), and one a middleware uses until the middleware is (`400-49`).

### Schedules

A schedule runs a procedure on a five-field `cron` expression or every `intervalMs` milliseconds, with fixed
`args`. The request is [`SAVE_SCHEDULE`](protocol.md#save_schedule). Cron is evaluated in `scriptTimeZone`, and a
daily schedule fires once across a daylight saving change. Like a trigger it runs as its definer, who needs script
`RUN` on the project, or it is disabled.

- A schedule fires at most once per due instant. A run still going when the next one is due is skipped, and runs missed
  while a node was down are skipped too, not caught up. A job that must not miss anything should be idempotent and
  driven by the data, not by the clock.
- In a cluster each schedule is owned by one node. While membership is changing two nodes can briefly both think they
  own it, so a run can happen twice. Another reason to make jobs idempotent.
- A run isn't a transaction. Open your own `db.transaction(...)` if you need one.
- A run is skipped (and recorded as `SKIPPED`) when its definer or project is at its concurrency limit, and when the
  schedule was changed or deleted while the run was queued.
- `intervalMs` can't be below `scheduleMinIntervalMs` (`400-35`), and one user can have at most
  `maxSchedulesPerUser` schedules across every project (`400-33`).

### HTTP entrypoints

An entrypoint runs a procedure for an HTTP request. It maps a method and a path template of a project, such as
`GET /orders/{id}`, to the procedure, and the server's HTTP listener (`httpPort`, default `8990`) serves it at
`/{project}{path}`. The request is [`SAVE_ENTRYPOINT`](protocol.md#save_entrypoint), and the routing rules are in
[protocol.md](protocol.md#http-entrypoints). Like a schedule it runs as its definer, who needs script `RUN` on the
project, or it is disabled. Every entrypoint is public, so the definer's grants are what anyone on the network can
reach through it.

The procedure reads the request from `args`:

```json
{
  "entrypointName": "getOrder",
  "method": "GET",
  "path": "/orders/o1",
  "pathParams": {"id": "o1"},
  "query": {"expand": "lines", "tag": ["a", "b"]},
  "headers": {"accept": "application/json"},
  "body": null,
  "remoteAddress": "203.0.113.7"
}
```

`query` values are strings, or arrays for a repeated key. Header names are lower case. `body` is the parsed JSON for a
JSON `Content-Type`, a string for a textual one (`text/*`, a form, XML), a [`Buffer`](#buffer-and-path) of the raw bytes
for any other (`application/octet-stream`, `image/png`...), and `null` when there is none. A body sent without a
`Content-Type` is a string when it's valid UTF-8 and a `Buffer` otherwise.

What it returns is the response. An object with an integer `status` from 100 to 599 is an envelope, anything else is
sent as the body with `200`:

```js
import db from "db";
import args from "args";
const order = db.findById(db.name, "orders", args.pathParams.id);
if (order === null) {
  return {status: 404, body: {error: "no such order"}};
}
return {status: 200, headers: {"cache-control": "max-age=60"}, body: order};
```

- A string body is sent as `text/plain`, a `Buffer` or `Uint8Array` as raw bytes (`application/octet-stream` unless
  the envelope sets a `Content-Type`), anything else as JSON, and `null` as an empty body. Other typed arrays are JSON
  arrays of numbers.
- `Buffer` stays bytes only on the way in and out of HTTP. Saved with `db.save` it's stored as an array of numbers,
  like any `Uint8Array`; keep bytes in the project's files with [`fs`](#the-fs-module) instead.

```js
import fs from "fs";
import args from "args";
fs.writeFileSync(`/uploads/${args.pathParams.name}`, args.body);
const thumb = fs.readFileSync(`/thumbs/${args.pathParams.name}`);
return {status: 201, headers: {"content-type": "image/png"}, body: thumb};
```
- A run that fails answers `500` with only its `runId`. The message is in the server log and in the run history, since
  `ENTRYPOINT` is in `scriptRunHistoryFailureKinds` by default. A reply the server can't send (a bad header name or
  value, an empty header array) is recorded as a failure too, with `errorName` `InvalidEnvelopeError`. Never put a secret in
  an error either way.
- A run isn't a transaction. Open your own `db.transaction(...)` if you need one.
- `timeoutMs` on the entrypoint bounds a run (`entrypointTimeoutMs` by default, at most `entrypointMaxTimeoutMs`).
  The other `script*` budgets apply as to any run.
- Runs take script slots as their definer, so `maxConcurrentScriptsPerUser`, `maxConcurrentScriptsPerProject` and
  `maxConcurrentScripts` are what size an entrypoint's throughput, and `0` lifts each one. A request that finds no slot
  answers `503` with `Retry-After: 1`, and nothing ran.
- Under clustering every node serves every entrypoint and runs it where the request arrived, with no placement.

### HTTP middlewares

A middleware wraps the requests its `match` selects with a procedure of its own: `INGRESS` ones run before the
request's target and `EGRESS` ones after it, each phase by ascending `order`. The target is an entrypoint's procedure,
a static file or the server's `404`/`405`, and `match.targets` picks which (entrypoints only when it's missing). The
request is [`SAVE_MIDDLEWARE`](protocol.md#save_middleware), and the chain rules (egress on every response, failing
closed, one script slot, one deadline) are in [protocol.md](protocol.md#middlewares). Like an entrypoint it runs as its
definer.

A middleware decides with the `middleware` module, which exists only inside a middleware run:

```js
import db from "db";
import args from "args";
import { next, reject } from "middleware";
const token = (args.headers.authorization ?? "").replace(/^Bearer /, "");
const session = token === "" ? null : db.findById(db.name, "sessions", token);
if (session === null) {
  reject(401, {error: "unauthorized"}, {"www-authenticate": "Bearer"});
} else {
  next({locals: {user: session.user}});
}
```

```js
import db from "db";
import args from "args";
import { next } from "middleware";
db.save(db.name, "access_log", {path: args.path, status: args.response.status, user: args.locals.user ?? null});
next({headers: {"access-control-allow-origin": "*"}});
```

- `next(changes)` continues the chain, and `reject(status, body, headers)` answers with that response. The call is the
  decision, so `return next()` and a bare `next()` are the same, and the script's return value is ignored. Calling
  either one twice throws a `TypeError`, and a run that calls neither answers `500`.
- `reject` takes an integer `status` from 100 to 599, an optional body (sent like an entrypoint envelope's body) and
  optional headers whose values are strings, or non-empty arrays of strings for a header sent several times.

Each run's `args` is what the target gets, as earlier middlewares left it, plus `middleware`
(`{"name", "phase", "order"}`), `target` (`{"kind", "name"}`: `ENTRYPOINT`, `FILE` or `UNROUTED`, with the
entrypoint's or the mount's name, `null` for an unrouted path), `locals` (`{}` until a middleware sets some) and, in an
egress run, `response` (`{"status", "headers", "body"}`). `args.entrypointName` is `null` outside an entrypoint, and
`pathParams` is `{}` there. In `response.headers` a header sent once is a string and one sent several times is an
array, and `response.body` is `null` for a static file, whose bytes are streamed and never reach the script. The
target's `args` carry `locals` too.

An ingress `next(changes)` rewrites the request the next middlewares and the target read:

| Key | Effect |
|---|---|
| `headers` | Merged by name, lower-cased. A value is a string, and `null` removes the header |
| `query` | Merged by key. A value is a string or an array of strings, and `null` removes the key |
| `pathParams` | Merged by name. Only parameters the route declares, and values are strings |
| `body` | Replaces the body. A `Buffer` reaches the next runs as a `Buffer` |
| `locals` | Shallow-merged into `args.locals` |

An egress `next(changes)` rewrites the response:

| Key | Effect |
|---|---|
| `status` | Replaces the status, an integer from 100 to 599 |
| `headers` | Merged by name, case-insensitively. A value is a string or a non-empty array of strings (one header line each), `null` removes a header, and the envelope rules apply |
| `body` | Replaces the body: a string is sent as text, a `Buffer` as raw bytes, anything else as JSON, `null` empty. On a static file it drops the file and its representation headers (`Content-Type`, `ETag`, `Last-Modified`, `Content-Range`, `Content-Encoding`, `Accept-Ranges`) |
| `locals` | Shallow-merged, read by the next egress middlewares |

`method`, `path`, `entrypointName` and `remoteAddress` can't be changed: the route is already chosen and the caller's
address must stay trustworthy. Any other key, or a value that breaks a rule above, is a `TypeError` naming the key, and
the run fails like any other. `response.headers` holds the headers a script set, plus a static file's own; the
`Content-Type` the server infers from the body is added only when the reply is written. On a static file or an
unrouted path, ingress changes to `headers`, `query` and `body` reach the later middlewares, but the server's own answer
reads the original request.

A CORS setup for a front end on another origin, covering every entrypoint without an `OPTIONS` one for each. Give
the preflight middleware the lowest `order`, so an auth middleware never sees a preflight (browsers send it without
credentials), and a long `access-control-max-age`, since each preflight takes a script slot:

```js
import { reject } from "middleware";
reject(204, null, {
  "access-control-allow-origin": "https://app.example.com",
  "access-control-allow-methods": "GET, POST, PUT, DELETE",
  "access-control-allow-headers": "authorization, content-type",
  "access-control-max-age": "86400",
  "vary": "origin"
});
```

```json
{"type":"SAVE_MIDDLEWARE","project":"shop","name":"corsPreflight","phase":"INGRESS","order":-100,
 "match":{"methods":["OPTIONS"],"targets":["ENTRYPOINT","UNROUTED"]},"procedureName":"corsPreflight"}
{"type":"SAVE_MIDDLEWARE","project":"shop","name":"corsHeaders","phase":"EGRESS",
 "match":{"targets":["ENTRYPOINT","UNROUTED"]},"procedureName":"corsHeaders"}
```

where `corsHeaders` is `next({headers: {"access-control-allow-origin": "https://app.example.com", "vary": "origin"}})`.

A directory of static files only signed-in users may read, and a custom not-found page:

```js
import db from "db";
import args from "args";
import { next, reject } from "middleware";
const sid = /(?:^|;\s*)sid=([^;]+)/.exec(args.headers.cookie ?? "")?.[1];
const session = sid === undefined ? null : db.findById(db.name, "sessions", sid);
if (session === null) {
  reject(302, null, {location: "/shop/login"});
} else {
  next({locals: {user: session.user}});
}
```

```json
{"type":"SAVE_MIDDLEWARE","project":"shop","name":"adminOnly","phase":"INGRESS",
 "match":{"targets":["FILE"],"pathPrefix":"/admin"},"procedureName":"requireSession"}
{"type":"SAVE_MIDDLEWARE","project":"shop","name":"notFoundPage","phase":"EGRESS",
 "match":{"targets":["UNROUTED"],"methods":["GET"]},"procedureName":"notFoundPage"}
```

where `notFoundPage` is `next({body: "<h1>Not found</h1>", headers: {"content-type": "text/html"}})`.

### Live entrypoints

An entrypoint saved with `"live": true` (always a `GET`) can answer with a stream of [server-sent
events](protocol.md#live-entrypoints) instead of one reply. Its procedure decides with the `live` module, which exists
only inside a live entrypoint's run:

```js
import db from "db";
import args from "args";
import { stream } from "live";
const order = db.findById(db.name, "orders", args.pathParams.id);
if (order === null) {
  return {status: 404, body: {error: "no such order"}};
}
const byOrder = {fieldOperatorType: "EQUALS", field: "orderId", value: order._id};
stream({
  order: {collection: "orders", pipeline: [{type: "FILTER", operator: {fieldOperatorType: "EQUALS", field: "_id", value: order._id}}]},
  lines: {collection: "order_lines", pipeline: [{type: "FILTER", operator: byOrder}]}
}, {
  headers: {"access-control-allow-origin": "*"},
  while: {collection: "sessions", pipeline: [{type: "FILTER", operator: {fieldOperatorType: "EQUALS", field: "_id", value: args.query.token ?? ""}}]}
});
```

```js
const events = new EventSource("/shop/orders/o-17/live");
events.addEventListener("order", (e) => render(JSON.parse(e.data)[0]));
events.addEventListener("lines", (e) => renderLines(JSON.parse(e.data)));
events.addEventListener("end", () => events.close());
```

- `stream(queries, options)` takes one query, `{collection, pipeline, project}`, whose results arrive as unnamed
  `message` events, or an object of named queries whose results arrive as events of each name. `pipeline` is
  written as in `db.aggregate`. Like every request a procedure makes, a query reads only the entrypoint's own project: `project` may name it and nothing else, and a query naming another one, or one `db.aggregate` would
  refuse, answers `500` instead of opening the stream; its run is recorded with `errorName` `LiveStreamRefusedError`.
- `options.headers` adds response headers, with the rules of an envelope's `headers`; `content-type` and
  `cache-control` belong to the stream. `options.while` is a query that keeps the stream open while it finds something.
  Each query is recomputed on its own, so the results of the change that empties it may arrive just before the `end`
  events or not at all. Guard with something outside the streamed data, such as the caller's session, and close the
  stream from the client when the data itself says it is over.
- The call is the decision, like `next()` in a middleware: the script's return value is ignored after it, and a second
  call throws a `TypeError`. A run that never calls it answers like any entrypoint. A query that isn't an object with a
  string `collection` and an array `pipeline`, an unknown key, a name other than 1-64 letters, digits, `_` or `-`, and
  the name `end` are `TypeError`s; more than `maxLiveQueriesPerStream` queries is a `RangeError`.
- The run only opens the stream. The queries run afterwards, outside any script, as the entrypoint's definer, so the
  run holds its script slot only until it returns. Every rule of the stream itself (events, ends, reconnects, limits) is
  in [protocol.md](protocol.md#live-entrypoints).

### Script operators

An `AGGREGATE` can run a script in three places: a `SCRIPT` operator in a `FILTER`, a `SCRIPT` value in a `MAP`, and the
`REDUCE` step. The formats are in [protocol.md](protocol.md#script-operators-simplejs-in-the-pipeline).

```json
{"type":"FILTER","operator":{"script":"export default (doc) => doc.price * doc.qty > 100;"}}
```

The callable is the module's `export default`, or its top-level `return`. An async or generator function is refused,
since the call can't leave the thread holding the read locks.

One interpreter serves the whole query, so `scriptOperatorInstructionBudget` and `scriptOperatorTimeoutMs` bound
the query, not each document. A runaway predicate stops the query instead of getting a fresh budget per document. There is no
`db`, no `fetch` and no console. A `MAP` script's value counts against `maxDocumentBytes` (`400-28`) and the pipeline's
result budget (`400-36`) like any other field, and a `REDUCE` result against `scriptMaxResultBytes`. A `SCRIPT` filter
never uses an index, so put it after an indexed `FILTER`. Running a script operator needs a script grant on the
project (`READ` is not enough), and a `LISTEN` can't contain one (`400-19`).

### Run history

Unless `scriptRunHistoryEnabled` is off, every finished run is written to the reserved `script_runs` collection of the
project it ran in, so you can find out what ran, what it cost and why it failed with an ordinary `AGGREGATE`. A row
holds the run's identity, outcome, attempt number and metrics, and with `scriptRunHistoryIncludeLogs` its console
output.

| `outcome` | The run |
|---|---|
| `OK` | Finished |
| `ERROR` | Failed: it threw, timed out or ran out of a budget |
| `CANCELLED` | Was stopped with `CANCEL_SCRIPT_RUN` |
| `REJECTED` | Was a before trigger that refused the write |
| `DEAD_LETTERED` | Was the last attempt of an after trigger, which was then set aside |
| `SKIPPED` | Never started, for example a trigger whose definer is gone or a schedule past a script concurrency limit |

`username` is whose permissions the run had, as in [`LIST_SCRIPT_RUNS`](protocol.md#list_script_runs-admin-only): the
caller, the definer, or the writer for a before trigger. `nodeId` is the node it ran on, `local` on a standalone server.
`procedureName` is `null` on a `SERVICE` row, whose `name` is the service.

Anyone with `READ` on the project can read every row, including error messages, stacks and logs of runs by other users
and of triggers running with more authority. Keep credentials in [secrets](#configs-and-secrets): a secret the run read
is masked in its logs, error and stack before they reach the history, but nothing else is, so a password pasted into
a procedure or passed in `args` is published to every reader of the project. What the masking covers is in
[Secrets and redaction](#secrets-and-redaction).

- The collection is created on the first run. Clients can read and index it but not write to it, and triggers
  don't fire on it.
- `scriptRunHistoryKinds` picks what is recorded. By default it is procedures, triggers, schedules and services (one
  `SERVICE` row per instance lifetime, named after the service and run by its definer, from its start to its stop or
  failure, with the failure as its error and no metrics or logs); ad-hoc
  `RUN_SCRIPT` and `ENTRYPOINT` are opt-in, since every HTTP request would add a row, and `BEFORE_TRIGGER` records only
  refusals.
- `scriptRunHistoryFailureKinds` records the failed runs of its kinds even when `scriptRunHistoryKinds` leaves them out:
  by default `ENTRYPOINT` and `MIDDLEWARE`, so the `runId` a failed request answers with always finds its row while
  successful requests write nothing. A failed run is one that ended in an error, was cancelled or was
  dead-lettered.
- Rows are written in the background and best effort. At most `scriptRunHistoryQueueMaxRuns` wait to be written; past
  that a run is not recorded and is counted in `historyDropped`.
- Every `scriptRunHistorySweepIntervalMs` the owner deletes rows older than `scriptRunHistoryRetentionMs` and the oldest ones past
  `scriptRunHistoryMaxRows`.
- A message or log line shaped like a custom type (`#tag(fix)`) is stored with a leading backslash (`\#tag(fix)`) so it
  reads back as a string.

### Under clustering

A script sees the cluster the way a client does. Each `db` call is routed to the collection's owner, and
`db.transaction` can span owners through the same two-phase commit the wire protocol uses. The owner checks the user's
permissions against its own copy, so a grant made a moment before the run can still answer `403-1` once.

A [debug session](#debugging) pauses a run on whichever node it executes. Where the run itself executes is chosen by
script load and locality (`scriptRoutingEnabled`, on by default). If the
chosen node never reports back, `RUN_SCRIPT` answers `503-7` and does not run it again, because it may already have run
there. A before trigger runs on the collection's owner. More in [clustering.md](clustering.md#scripts).

## What a run returns

The result is the top-level `return` if the script runs one, else `export default`, else an object of the named
exports, else `null`. A `RUN_SCRIPT` that registers tests answers [the test report](#assert-and-test) instead. A promise there is awaited, and one still pending when everything else has finished fails the run
with `400-20`. The result is measured against `scriptMaxResultBytes` (`400-15`).

`Infinity`, `-Infinity` and `NaN` can't go into a result or a document and are a `TypeError`. `JSON.stringify` still
turns them into `null`, and so do a `MAP` script value and a `REDUCE` accumulator. A `FILTER` predicate is only tested,
so the usual JavaScript truthiness applies.

Every run also reports:

- `logs`: the newest `scriptMaxLogLines` lines of console output, each cut at `scriptMaxLogLineChars`, with
  `logsTruncated` when something was dropped.
- `metrics`: instructions, peak memory, `db` operations and duration, each next to its budget. An aborted run still
  reports what it used.
- `stack`: on an error, the frames it came from, so an unattended trigger tells you where it broke. A timeout or
  cancellation has no frames, since it isn't a bug in the script.

```
TypeError: Cannot read properties of null (reading 'total')
    at applyRule (procedures/rules:12:7)
    at onWrite (procedures/audit:31:14)
    at main:4:1
```

A running script can be listed with [`LIST_SCRIPT_RUNS`](protocol.md#list_script_runs-admin-only) and stopped with
[`CANCEL_SCRIPT_RUN`](protocol.md#cancel_script_run-admin-only). Cancelling is checked at the same points as the other
limits, so a run blocked in a `db` call stops when that call returns. It answers `408-2`.

## Debugging

A debugger can pause any procedure while it runs, step through it and look at its variables, whatever started
the run: `CALL_PROCEDURE`, an HTTP entrypoint or middleware, an after trigger, a before trigger, a schedule, or another
procedure importing it. A [service](#services) is the exception: it is never paused. The VS Code extension does this
through its `mpp` debugger (see [its README](../clients/vscode/README.md#debugging)), and every client has a debug API.
The wire operations are in [protocol.md](protocol.md#debugging-procedures).

### Attaching

A debug session is attached to one project by a user with script `MANAGE` on it. While it is attached, a run of that
project pauses at its breakpoints if the session may see it:

- an admin or an owner of the project sees every run;
- any other user sees the runs that run as them: their own calls, and the triggers, schedules, entrypoints and
  middlewares they defined (a before trigger runs as the user who wrote).

Anything else would let a `MANAGE` user read another user's `args` (an HTTP request's headers, a document being
written) or evaluate `db` calls with a definer's authority. A run the session may not see just runs.

A breakpoint names a procedure and a line, so it pauses the procedure however it was reached, imported ones included.
Each line moves to the first statement at or after it. An ad-hoc `RUN_SCRIPT` has no name, so its breakpoints name its
full source instead: the server keys them by the source's SHA-256 and pauses the top level of any `RUN_SCRIPT` of the
project whose script is that exact text, so a test file debugged from an editor pauses at its own lines and an edited
file simply stops matching. Its frames show the module `main` with that hash as `sourceHash`. A `debugger;` statement
pauses too, with no breakpoint set.

Breakpoints take a `condition` (pause only when the expression is truthy; one that throws pauses and reports the error),
a hit count (`3` means from the third hit on, `== 3` only the third, `% 2` every other one) and a log message: a
logpoint never pauses and prints its text, with each `{expression}` replaced by its value. A session can also pause on
every thrown error, caught or not, at the statement that threw it.

A session attached while a run is already going (a schedule stuck in a loop) takes that run over within a few
instructions, so it can be paused.

### What a pause shows

- The call stack of the paused run, innermost first, with each frame's procedure and line. Frames of an async function
  show the function's own callers up to its first `await`, like an error's stack.
- Each frame's scopes: `Block`, `Local` (with `this`), `Closure` and `Module`. A `let` or `const` not reached yet shows
  as `<uninitialized>`, and the built-in globals are left out.
- Values without running any of your code: a getter shows as `get` and isn't called, a proxy shows its target and
  handler without a trap firing, strings are cut at 1,024 characters, and arrays, maps and sets list their elements
  500 at a time.
- The source each frame runs, as that run compiled it, so a procedure saved again while a run is paused still shows
  the lines it is paused on.

Evaluating an expression (a watch, a hover, the debug console) runs it in the selected frame, on the paused run, with
its authority. It is real code: `x = 5` changes `x`, a `db.save` writes, and the instructions count against the run's
budget, so a run that exhausts it while you evaluate ends. Breakpoints don't fire inside an evaluation. `await` and
`yield` are refused.

### Stepping

`Step over` stops at the next line of the same function, `step into` at the next line anywhere (inside the function
being called), `step out` at the next line of the caller. Stepping over an `await` stops on the next line of the same
async function once it resumes, and other code may run in between. Stepping works by line: several statements on one
line are one step, and a breakpoint on a line pauses once each time execution reaches it. `Release` continues and never
pauses that run again.

### What a pause costs

The run's deadline (`scriptTimeoutMs`, `triggerTimeoutMs`, `scheduleTimeoutMs`, an entrypoint's or a before trigger's
timeout) stops while it is paused, so a pause doesn't time the run out. Everything else a running script holds stays
held while it is paused:

- its script slots, so paused runs count against `maxConcurrentScripts*`;
- a before trigger's collection write lock and an open `db.transaction`'s locks, so other writers to those collections
  wait (the `stopped` event's `holdsLocks` is true for a before trigger, and for any other run while its transaction
  holds locks);
- a trigger thread, for an after trigger;
- for a schedule, its next occurrence, which is skipped while the run is still going;
- its [`net`](#the-net-module) sockets, which stay open, so a server with an idle timeout may close one under a long
  pause. The network doesn't pause either: a read that was waiting when the run paused keeps its
  `scriptNetReadTimeoutMs` and may reject as `net: read timed out` on resume.

Whoever is waiting for the run keeps waiting too: the client that sent `CALL_PROCEDURE` (its own request timeout
applies) and the HTTP caller of an entrypoint (its timeout too).

So every pause is bounded. One pause lasts at most `scriptDebugMaxPauseMs` (10 minutes), after which the run is released
and runs to its end. A session keeps at most `maxPausedRunsPerDebugSession` runs paused at once (8), and any
other run reaching a breakpoint just runs on, so a breakpoint on a busy entrypoint pauses a few requests, not all of
them. A paused run resumes when its session detaches, when the debugger's connection closes, when the server shuts
down, and, in a cluster, when the debugger's node stops renewing the session. `CANCEL_SCRIPT_RUN` stops a paused run
like any other.

### Under clustering

A session attached through one node pauses runs on every node. The pause, the stack, the variables and the stepping
are relayed between the node the run is on and the one the debugger is connected to. More in
[clustering.md](clustering.md#debug-sessions).

## Value types

The project's custom types come into a script as real values, so a geo or vector field can be read, changed and
created from a script.

| Global | Stored as | Properties | Methods |
|---|---|---|---|
| `Geo` | `#geo(lat,lng)` | `lat`, `lng`, `geoHash` | `toString`, `toJSON` |
| `Vector` | `#vector(v0,...,vn)` | `length`, `simHash` | `at`, `toArray`, `toString`, `toJSON` |
| `DbDateTime` | `#datetime(...)` | `year` to `second` | `toString`, `toJSON`, `toTemporal` |
| `DbTime` | `#time(...)` | `hour`, `minute`, `second` | `toString`, `toJSON`, `toTemporal` |

Each has a constructor and a `from(value)` that takes an instance, the stored text or an object with the properties
(an array for `Vector`). `toTemporal()` gives a `Temporal.PlainDateTime` or `PlainTime`, so the calendar arithmetic is
available on stored dates.

A value read from a document keeps its original text when it is saved back, so `#geo(45,-122)` stays `#geo(45,-122)`.
A value the script builds (`new Geo(45, -122)`) is written as `#geo(45.0,-122.0)`. A plain string in the stored form,
such as `'#geo(1,2)'`, becomes that type when it is saved, exactly as if it came over the wire, and a malformed one
(`'#geo(bad)'`) fails the write with a `TypeError`.

## Sandbox and resource limits

Every limit comes from the server's configuration, never from the request.

The instruction budget, the timeout, the call depth and cancellation are checked at loop iterations and function calls.
Time a run spends paused in a [debugger](#debugging) doesn't count against its timeout.
Native work counts too: a built-in that walks a big array, a regular expression that backtracks, a large string search
are all charged against the same budget and deadline. Going past one of them stops the run with `400-11`, `408-1` or
`408-2`, and a script can't catch it: `try`/`catch` doesn't see it and `finally` blocks don't run, so a script can't
dodge its own timeout.

`scriptMaxMemoryBytes` counts what a script allocates in bulk: long strings, arrays, typed arrays, JSON, the documents
it reads from the project, promises and coroutines. Past it the run stops with `400-12`. It is not a cap on the live
heap. Small allocations, one per instruction, are bounded only by the instruction budget, so size the two together.
What neither sees, like many copies of a big string, is caught by `scriptHeapCeilingPercent`: when the server's heap
stays above that percentage after a garbage collection, the script allocating is stopped.

A few limits throw ordinary, catchable errors instead:

- Recursion inside a built-in (`JSON.parse`, `JSON.stringify`, `structuredClone`, `flat`) stops at 256 levels with
  `RangeError: Maximum nesting depth exceeded`.
- A BigInt bigger than 2^24 bits is `RangeError: Maximum BigInt size exceeded`, and parsing more than 65,536 digits is a
  `RangeError` too.
- An array-like longer than `scriptMaxArrayLength` passed to `apply`, `Reflect.construct` or `Vector.from` is refused
  with `400-30`.

How many scripts run at once is limited per user (`maxConcurrentScriptsPerUser`, 32), per project
(`maxConcurrentScriptsPerProject`, 48) and per node (`maxConcurrentScripts`, 64). A caller at their own limit is refused
at once, and the node-wide one waits up to `scriptQueueWaitMs`; both answer `503-6`, which is safe to retry because
nothing ran. Triggers, schedules and entrypoints take the user and project slots as their definer: a trigger waits for a
slot and is retried later without losing an attempt, a schedule skips that occurrence, and an entrypoint answers `503`.
Before triggers, `TEST_TRIGGER` and script operators don't take slots, since a write refused for a slot would be a
failed write. The worst case for script memory is `maxConcurrentScripts + triggerThreads + scheduleThreads` times
`scriptMaxMemoryBytes`, on top of `cacheMaxBytes`.

### `fetch`

Scripts can make HTTP requests with `fetch` from `RUN_SCRIPT`, procedures, triggers, schedules and entrypoints, but not
from before triggers or script operators, which hold locks. It is on by default with `scriptFetchAllowlist=*`, which
means any public host. You should narrow it, and the server warns about it at every startup.

- The allowlist takes exact hosts, `*.example.com` wildcards or `*`. An empty list denies everything.
- Only public addresses are reached. Loopback, private, link-local (the cloud metadata endpoint), CGNAT and other
  internal ranges are refused, even through a DNS name, unless the exact host is in the list. A wildcard never opens
  them.
- `fetch(input, init?)` takes a URL string, a `URL` or a [`Request`](#web-apis), and answers a `Response`:
  `res.headers.get("content-type")`, `res.ok`, `res.status`, and a body read once. Call `res.clone()` first to read it
  twice.
- Only `http` and `https`, and redirects are not followed.
- `signal` cancels the request: `fetch(url, { signal: AbortSignal.timeout(2000) })`. An aborted signal rejects with
  its `reason` (an `AbortError` or `TimeoutError` `DOMException` by default) and interrupts the request. A `signal`
  that is not an `AbortSignal` rejects with a `TypeError`.
- `ca` in the options trusts a private certificate authority, such as the one Elasticsearch 8 generates at its first
  start: `fetch(url, { ca: caPem })`. It is one or more PEM certificates, like `ca` in `net`, and it replaces the
  JDK's own store for that request instead of adding to it. The host name is still checked against the certificate.
  A `ca` that is not a string rejects with a `TypeError`. A `ca` with no certificate in it, or a server it doesn't
  trust, rejects with `fetch failed`. A request with a `ca` opens its own connection, which isn't reused.
- `cert` and `key` present a client certificate, for an API behind mutual TLS: `fetch(url, { cert, key })`, with the
  same formats as in `net`. They are given together or not at all, or the call rejects with a `TypeError`. A key that
  can't be read or doesn't belong to the certificate, or a server that refuses the certificate, rejects with
  `fetch failed`.
- The response body is bytes: `text()` and `json()` decode it with the charset in `Content-Type` (UTF-8 when there is
  none), `arrayBuffer()` answers an `ArrayBuffer` and `bytes()` a `Uint8Array`, each a new copy, so images, PDFs and
  archives arrive intact. A request `body` may be a string (sent as UTF-8 with `content-type: text/plain;charset=UTF-8`
unless the script sets one), an `ArrayBuffer`, a typed array such as a
  `Buffer` or a `Uint8Array`, or a `DataView`; only the bytes the view covers are sent.
- A `URLSearchParams` body is sent form-encoded with `content-type: application/x-www-form-urlencoded;charset=UTF-8`,
  a `FormData` body as `multipart/form-data` with a generated boundary (files carry their name and type), and a `Blob`
  body with its own type; a `content-type` the script sets itself wins. The response also has `blob()`, a `Blob`
  typed by the response's `Content-Type`.
- `scriptFetchProxy` sends every request through an HTTP proxy (https tunnels with `CONNECT`). The allowlist and the
  private-address rule still apply to the target; a host that doesn't resolve on the server goes to the proxy only
  when `scriptFetchAllowlist` names it exactly. Proxy authentication is not supported.
- A compressed response is not decompressed for you: ask for it with `accept-encoding: gzip` and pass `await
  res.bytes()` to [`zlib.gunzipSync`](#the-zlib-module). `scriptFetchMaxResponseBytes` counts the compressed bytes.
- `res.body` is a byte [`ReadableStream`](#streams) read from the socket as the script asks for it, one chunk of up to
  64 KiB per read, so a script can start on the first bytes, stop early with `reader.cancel()` (which closes the
  connection) or abort with the request's `signal`. `text()`, `json()`, `arrayBuffer()`, `bytes()`, `blob()` and
  `formData()` read the whole body and stop at `scriptFetchMaxResponseBytes`; a body read through `res.body` is not
  bound by that cap, only by the memory budget (every chunk is charged to `scriptMaxMemoryBytes` as it arrives, and
  that budget counts every byte the run ever allocated, so a streamed download can be as large as the budget, not
  larger). `scriptFetchTimeoutMs` bounds the whole exchange, body included, and a run can have at most
  `maxConcurrentFetchesPerRun` requests in flight. A body the script never reads or cancels is closed when the run ends.
  A read that fails partway rejects with `fetch: network error`, never ends the body early.
- A `ReadableStream` body uploads as it is produced, with `Transfer-Encoding: chunked`; `fetch` (and `Request`) need
  `duplex: "half"` for it, as in browsers. The stream is read on the script thread into the request, so a producer
  faster than the network buffers in memory (charged like any allocation) rather than waiting.
- A refused host rejects with `fetch: host not allowed`. Any other network failure is just `fetch failed`, with the
  cause in the server log, so a script can't use the error text to scan ports.

## Configuration

These are the keys that shape scripting. What each one means and its default are in
[operations.md](operations.md#configuration).

| Group | Keys |
|---|---|
| Switches | `scriptsEnabled`, `triggersEnabled`, `schedulesEnabled` |
| Sandbox | `scriptInstructionBudget`, `scriptTimeoutMs`, `scriptMaxDepth`, `scriptMaxMemoryBytes`, `scriptHeapCeilingPercent`, `scriptMaxSourceBytes`, `scriptMaxResultBytes`, `scriptMaxArrayLength`, `scriptMaxLogLines`, `scriptMaxLogLineChars` |
| Imports | `scriptProcedureImportEnabled`, `scriptTextImportEnabled` |
| Cursors | `scriptCursorBatchSize`, `scriptCursorMaxBatchSize` |
| `fetch` | `scriptFetchEnabled`, `scriptFetchAllowlist`, `scriptFetchTimeoutMs`, `scriptFetchMaxResponseBytes`, `maxConcurrentFetchesPerRun`, `scriptFetchProxy` |
| `net` | `scriptNetEnabled`, `scriptNetAllowlist`, `scriptNetConnectTimeoutMs`, `scriptNetReadTimeoutMs`, `maxSocketsPerRun`, `scriptNetMaxBytes` |
| Concurrency | `maxConcurrentScripts`, `maxConcurrentScriptsPerUser`, `maxConcurrentScriptsPerProject`, `scriptQueueWaitMs` |
| Debugging | `scriptDebugEnabled`, `maxDebugSessions`, `maxPausedRunsPerDebugSession`, `scriptDebugMaxPauseMs` |
| Procedures | `maxProceduresPerProject`, `procedureCacheMaxEntries`, `procedureCacheMaxBytes` |
| Locale | `scriptTimeZone`, `scriptLocale` |
| Triggers | `triggerThreads`, `triggerQueueMaxRuns`, `triggerQueueMaxBytes`, `maxTriggersPerCollection`, `triggerTimeoutMs`, `triggerMaxDepth`, `triggerRunLogEnabled`, `triggerRunRetentionMs`, `triggerMaxAttempts`, `triggerRetryBackoffMs`, `triggerRetryMaxBackoffMs`, `triggerDeadLetteredRunRetentionMs`, `maxDeadLetteredRunsPerProject` |
| Before triggers | `beforeTriggerInstructionBudget`, `beforeTriggerTimeoutMs` |
| Schedules | `scheduleThreads`, `scheduleQueueMaxRuns`, `scheduleTickIntervalMs`, `scheduleRefreshIntervalMs`, `scheduleTimeoutMs`, `scheduleMaxTimeoutMs`, `maxSchedulesPerProject`, `maxSchedulesPerUser`, `scheduleMinIntervalMs` |
| Entrypoints | `httpPort`, `httpBindAddress`, `httpMaxConnections`, `httpMaxRequestBytes`, `httpReadTimeoutMs`, `httpIdleTimeoutMs`, `entrypointTimeoutMs`, `entrypointMaxTimeoutMs`, `maxEntrypointsPerProject` |
| Script operators | `scriptOperatorInstructionBudget`, `scriptOperatorTimeoutMs`, `scriptOperatorMaxSourceBytes` |
| Resources | `resourceKeyPath`, `maxResourcesPerProject`, `resourceMaxValueBytes` |
| Services | `servicesEnabled`, `maxServicesPerNode`, `maxServicesPerProject`, `serviceMaxMemoryBytesPerProject`, `serviceMaxInstructionsPerSecondPerProject`, `serviceIdleTimeoutMs`, `serviceStartTimeoutMs`, `serviceStopTimeoutMs`, `serviceCallTimeoutMs`, `serviceMaxCallTimeoutMs`, `serviceMaxPendingCalls`, `serviceTurnInstructionBudget`, `serviceTurnTimeoutMs`, `serviceTurnMaxMemoryBytes`, `maxSocketsPerService`, `serviceRestartBackoffMs` |
| History | `scriptRunHistoryEnabled`, `scriptRunHistoryKinds`, `scriptRunHistoryFailureKinds`, `scriptRunHistoryRetentionMs`, `scriptRunHistoryIncludeLogs`, `scriptRunHistoryMaxErrorChars`, `scriptRunHistoryQueueMaxRuns`, `scriptRunHistoryMaxRows`, `scriptRunHistorySweepIntervalMs` |
| Cluster | `scriptRoutingEnabled`, `scriptLocalityWeight` |

## Measuring conformance

SimpleJS is tested against the official tc39/test262 suite, filtered to what a stored script can reach, and passes
all of it. CI fails on any new failure, and also on a known failure that starts passing, so the baseline in
`config/test262-baseline.txt` stays honest. `config/test262-exclusions.txt` lists what is not measured and why. Tests
that need sloppy mode are skipped.

```bash
python3 test_utils/test262/test262.py --fetch             # download the pinned corpus
python3 test_utils/test262/test262.py --gate baseline     # what CI runs
python3 test_utils/test262/test262.py --update-baseline   # after fixing a gap
```
