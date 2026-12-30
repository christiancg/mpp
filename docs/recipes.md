# Recipes

Ways to build the usual parts of an app on MPP: bringing in npm packages, user accounts with sign-in, Google
sign-in, live order status, CORS and money. Everything here runs with the server as shipped. [`examples/auth`](../examples/auth) is a
whole project you can deploy with `--push`, and the `examples` integration suite (`test_utils/test_examples.py`) runs
every flow below against it.

## Using npm packages

SimpleJS has no `require` and no `node_modules`. A script can import only built-in modules, its project's procedures
and [shared modules](simplejs.md#shared-modules). A package from npm is therefore bundled into one ES module first and
saved as one of those.

### Bundling a package

Bundle with [esbuild](https://esbuild.github.io/), naming only what you use so the rest is left out:

```bash
npm install --save-dev esbuild jose
echo 'export { SignJWT, jwtVerify, createRemoteJWKSet } from "jose";' > jose-entry.js
npx esbuild jose-entry.js --bundle --format=esm --platform=neutral --main-fields=module,main --minify \
  --external:'node:*' --external:crypto --external:events --external:util --external:url --external:querystring \
  --external:buffer --external:path --external:zlib --external:fs --external:stream --external:assert \
  --outfile=procedures/jose.js
```

- `--platform=neutral` keeps esbuild from assuming Node or a browser, and `--main-fields=module,main` picks a package's
  ES module build when it has one.
- The `--external` flags leave imports of the [Node modules SimpleJS ships](simplejs.md#events-util-url-querystring-and-crypto)
  (`crypto`, `buffer`, `zlib` and the rest) as imports, so the bundle uses the built-in, native ones. Without them
  esbuild fails on a package such as `bcryptjs` that imports `crypto`.
- Save the bundle as a procedure (`procedures/jose.js` in a mirror, then `import { jwtVerify } from "procedures/jose"`).
  Anyone with script `MANAGE` on the project can. An admin can instead save it once as a shared module
  (`shared/jose.js`, pushed with `--push --with-shared`) for every project that needs it.
- A procedure or shared module is at most `scriptMaxSourceBytes` (256 KiB) of source. The full `zod` bundles to about
  450 KiB and is refused with `400-10`; `zod/mini` with named imports is 18 KiB. Raise the key in `mpp.cfg` if a package
  you need is larger.

### What works

These were bundled as above and run in a procedure:

| Package | Notes |
|---|---|
| `jose` | HS256, RS256 and ES256 sign and verify, remote JWKS, tampered tokens rejected |
| `zod/mini` | Schemas, `safeParse`, `prettifyError` |
| `date-fns`, `dayjs` | Parsing, arithmetic and formatting |
| `nanoid`, `uuid` | v4 and v7 ids |
| `lodash-es` | Named imports |
| `validator` | `isEmail`, `isURL`, `escape` |
| `marked`, `mustache` | Markdown to HTML, logic-less templates |
| `otpauth` | TOTP secrets, codes and `otpauth://` URIs, for two-factor sign-in |

Two kinds of package don't work:

- Packages that generate code at run time. `ajv` compiles each schema with `new Function`, which SimpleJS refuses on
  purpose. Validate with the collection's own [JSON Schema](protocol.md#schema-validation) or with `zod/mini`.
- Packages that do heavy work in plain JavaScript. A script runs in an interpreter, so CPU-bound code is much slower
  than in Node: `bcryptjs` at cost 10 doesn't finish within the default 5-second deadline. Use the built-in `crypto`
  instead, whose hashes and KDFs run natively (see [Passwords](#passwords)).

## Users and sign-in

[`examples/auth`](../examples/auth) is a mirror directory (the [VS Code
extension's](../clients/vscode/README.md#the-mirror) layout) with sign-up, sign-in with email and password, sessions, a
middleware that guards `/api`, sign-in throttling, password reset by email, sign in with Google and a schedule that
deletes expired documents. It has no third-party code.

| Route | Does |
|---|---|
| `POST /auth/signup` | `{email, password}`: creates the user, answers `201` and a session cookie, or `409` if the email is taken |
| `POST /auth/login` | `{email, password}`: answers `200` and a session cookie, `401`, or `429` after five failures in 15 minutes |
| `POST /auth/logout` | Ends the session and clears the cookie |
| `GET /api/me` | The signed-in user; everything under `/api` answers `401` without a session |
| `POST /auth/password-reset` | `{email}`: mails a reset link if the email is known, always `202` |
| `POST /auth/password-reset/confirm` | `{token, password}`: sets the password and signs out every session |
| `GET /auth/google` | Starts sign in with Google |
| `GET /auth/google/callback` | Where Google sends the user back |

### Deploying the example

Set your values in `resources/google.json` (client id, redirect URI, where to land after sign-in) and
`resources/mail.json` (your mail provider's send endpoint, sender and reset page), then push the directory and set the
two secrets, which never go in the mirror:

```bash
java -jar mpp.jar --push examples/auth --project shop
java -jar mpp.jar \
  --exec '{"type":"SAVE_RESOURCE","project":"shop","name":"googleClientSecret","kind":"SECRET","value":"..."}' \
  --exec '{"type":"SAVE_RESOURCE","project":"shop","name":"mailApiKey","kind":"SECRET","value":"..."}'
```

From VS Code instead, create the empty project, choose **Pull Project into Directory...** on it with the example's
directory, run **MPP: Push**, and set the two secrets with **Set Secret Value...**.

The entrypoints are then served at `/shop/auth/...` on the HTTP port. `--push` creates a collection only from a directory
that holds a `schema.json` or an `indexes.json`, so every collection of the example has one. The scripts call
`oauth2.googleapis.com`, `www.googleapis.com` and your mail provider: list those in `scriptFetchAllowlist`.

### Unique emails

A [unique index](protocol.md#create_index) refuses a second document with the same value. Put it in the collection's
`indexes.json`, or create it with a client:

```json
[{"field": "tenantId,email", "unique": true}, "createdAt"]
```

A client gets the refusal as `409-26`. A script gets an error with its message, which names the index:

```js
try {
    db.save(db.name, "users", { tenantId, email });
} catch (error) {
    if (error.message.includes("unique index: tenantId,email")) {
        return { status: 409, body: { error: "email already registered" } };
    }
    throw error;
}
```

The example shows the other way, which needs no index: it keeps a second collection, `emails`, whose
`_id` is the SHA-256 of the lower-cased email. `db.insert` refuses an `_id` that exists, and the insert and the user
are written in one transaction, so two concurrent sign-ups for one email create one user (`procedures/auth.js`):

```js
export function createUser(email, fields) {
    const userId = crypto.randomUUID();
    try {
        db.transaction(() => {
            db.insert(db.name, "emails", { _id: digest(email), userId });
            db.save(db.name, "users", { _id: userId, email, createdAt: Date.now(), ...fields });
        });
    } catch (error) {
        if (db.findById(db.name, "emails", digest(email)) !== null) {
            return null;
        }
        throw error;
    }
    return userId;
}
```

Choose it when the key must be something the document does not store, such as a hash.

### Passwords

Passwords are hashed with the built-in `crypto.scrypt`, which runs natively. OWASP's recommended `N=2^17` needs
128 MiB, more than the default `scriptMaxMemoryBytes` (64 MiB), so the example uses OWASP's equivalent `N=2^14, r=8,
p=5`, about 150 ms per hash. The salt and the hash are stored together as `scrypt$<salt>$<hash>`, and a sign-in for an
unknown email still runs one hash against a fixed dummy, so the answer takes as long either way.

```js
export function hashPassword(password) {
    const salt = crypto.randomBytes(16);
    const hash = crypto.scryptSync(password, salt, 32, SCRYPT);
    return `scrypt$${salt.toString("base64url")}$${hash.toString("base64url")}`;
}
```

### Sessions

A session token is 32 random bytes. The `sessions` collection stores only its SHA-256 as `_id`, so a copy of the data
doesn't hold usable tokens. The token travels in an `HttpOnly; Secure; SameSite=Lax` cookie named `sid`, and the
`requireSession` middleware also takes it as `Authorization: Bearer <token>` for clients that aren't browsers. It
passes the user on in `locals`:

```js
const session = currentSession(args.headers);
if (session === null) {
    reject(401, { error: "sign in first" }, { "www-authenticate": "Bearer" });
} else {
    next({ locals: { userId: session.userId } });
}
```

`SameSite=Lax` keeps other sites from posting with the cookie. A front end on another origin also needs
[CORS](#cors) and `credentials: "include"` on its `fetch` calls.

### Throttling sign-in

`login_attempts` counts failures per email in a 15-minute window, and the sixth attempt answers `429` with
`Retry-After`, even with the right password. The count is read and written without a transaction, so a burst of
concurrent attempts can undercount a few; add a second key on `args.remoteAddress` to also slow one address trying
many emails.

### Password reset

The reset request stores the SHA-256 of a random token with an expiry and writes the mail to an `outbox` collection.
An after [trigger](simplejs.md#triggers) on `outbox` sends it with `fetch` and deletes the document. The request answers
`202` at once, whether or not the email exists, and a provider that fails is retried by the trigger with backoff.
Confirming deletes the token, sets the new hash and deletes every session of the user, in one transaction.

### Sign in with Google

`googleStart` and `googleCallback` run the OpenID Connect authorization code flow with PKCE:

1. The start stores a random `state`, a PKCE verifier and a `nonce` in `oauth_states`, sets `state` in a short-lived
   `oauth` cookie and redirects to Google with the verifier's SHA-256 as `code_challenge`.
2. The callback refuses a `state` it doesn't hold or that isn't the browser's cookie (a forged or replayed callback),
   deletes it, and exchanges the code for tokens with the client secret and the verifier.
3. The `id_token` is checked in `procedures/oidc.js` with [`crypto.subtle`](simplejs.md#web-crypto-cryptosubtle):
   its RS256 signature against Google's published keys, its issuer, audience and expiry, then its `nonce`, and
   `email_verified` must be true.
4. A verified email that already has an account signs in to it; a new one gets a user without a password. The answer
   sets the session cookie and clears `oauth` with two `Set-Cookie` lines.

Another OpenID Connect provider works the same way: change the endpoints, issuer and client id in
`resources/google.json`.

### Expired documents

Collections have no TTL. The `purgeExpired` schedule runs every 10 minutes and deletes expired sessions, reset tokens,
sign-in windows and pending Google sign-ins with `db.deleteWhere` on an indexed field. A single `deleteWhere` is
refused past `deleteMaxMatches`, so a collection where many documents expire per run needs a shorter interval.

## Counters and stock

Change a number with `db.updateById` or `db.update`, never with `findById` followed by `save`: between those two calls
another run can write the document, and its change is lost. The server computes the new value itself, and a missing
field counts as 0:

```js
db.updateById(db.name, "pages", "home",
    { set: [{ field: "views", operator: { type: "SUM", operands: ["views", 1] } }] });
```

It answers `false` if the document doesn't exist. To take one from stock only if some is left, put that in the condition
and look at the count:

```js
const inStock = { conjunctionType: "AND", operators: [
    { fieldOperatorType: "EQUALS", field: "_id", value: productId },
    { fieldOperatorType: "GREATER_THAN", field: "stock", value: 0 }] };
const taken = db.update(db.name, "products", inStock,
    { set: [{ field: "stock", operator: { type: "SUBTRACT", operands: ["stock", 1] } }] });
if (taken === 0) {
    return { status: 409, body: { error: "sold out" } };
}
```

The stock never goes below 0, however many buyers arrive at once. An increment sent again counts again, so don't resend
one whose outcome you don't know. See [`SAVE`](protocol.md#save-insert-or-update) for every operand and the retry rules.

## Search

A search box over products or people needs no extra service. `TEXT` with `prefix` answers as the user types, ignoring
case and accents, so `caf cr` finds "Café crème":

```js
const hits = db.aggregate(db.name, "products", [
    { type: "FILTER", operator: { fieldOperatorType: "TEXT", field: "title", value: args.q, prefix: true } },
    { type: "LIMIT", limit: 20 }]);
```

`match: "ANY"` finds documents with at least one of the words, and `match: "PHRASE"` keeps the words together and in
order. For a shape rather than words, such as a SKU or an email domain, use `REGEX`, a JavaScript regular
expression: `{ fieldOperatorType: "REGEX", field: "sku", value: "^AB-\\d{4}$" }`, with `flags: "i"` to ignore case.
Put an index on the field you search: both operators then test each distinct value once instead of every document,
and a `REGEX` starting with `^` and a literal only looks at the values that start with it. For descriptions, articles
or other long text, where almost every value is distinct, create a text index instead:
`{"type":"CREATE_INDEX", ..., "field":"body", "text":true}`. `TEXT` then reads only the documents holding the words.
See
[Pattern and word search](protocol.md#pattern-and-word-search) for the rules.

## Live order status

A page that shows an order's status as it changes, without polling, is one live entrypoint. Save it with `"live": true`
on `GET /orders/{id}/live`, and have its procedure check the caller before streaming:

```js
import db from "db";
import args from "args";
import { stream } from "live";
const session = db.findById(db.name, "sessions", args.query.token ?? "");
const order = db.findById(db.name, "orders", args.pathParams.id);
if (session === null || order === null || order.userId !== session.userId) {
  return {status: 404, body: {error: "no such order"}};
}
const thisOrder = {fieldOperatorType: "EQUALS", field: "_id", value: order._id};
const thisSession = {fieldOperatorType: "EQUALS", field: "_id", value: session._id};
stream({collection: "orders", pipeline: [{type: "FILTER", operator: thisOrder}]}, {
  while: {collection: "sessions", pipeline: [{type: "FILTER", operator: thisSession}]}
});
```

```js
const events = new EventSource(`/shop/orders/${id}/live?token=${token}`);
events.onmessage = (e) => {
  const [order] = JSON.parse(e.data);
  showStatus(order.status);
  if (order.status === "delivered") {
    events.close();
  }
};
events.addEventListener("end", () => events.close());
```

- `EventSource` can't send headers, so pass the session in the query or a cookie; a middleware that checks
  `authorization` won't see one.
- The stream sends the order at once and again when it changes. The page closes it once the order is delivered.
- The `while` query ends the stream when the session is deleted, so signing out stops the updates. Don't use it to end
  the stream on `delivered`: each query runs on its own, so the stream can end before it sends that last status.
- Behind a reverse proxy, turn off response buffering for the path (the server already sends `X-Accel-Buffering: no`
  for nginx) and raise the proxy's read timeout above `liveHeartbeatIntervalMs`.
- Limits, reconnects and what ends a stream are in [protocol.md](protocol.md#live-entrypoints).

## CORS

A front end on another origin needs preflight answers and `Access-Control-*` headers on every response. Two
middlewares cover every entrypoint at once; see the CORS setup under [HTTP middlewares](simplejs.md#http-middlewares).
With cookies, answer with the exact origin, never `*`, and add `access-control-allow-credentials: true`.

## Money

Numbers are IEEE-754 doubles, so `0.1 + 0.2` is `0.30000000000000004`. Store amounts as integer cents (or the
currency's smallest unit): sums of integers stay exact up to 2^53, in scripts and in `AGGREGATE` alike. Format them
only for display:

```js
const total = order.lines.reduce((sum, line) => sum + line.priceCents * line.qty, 0);
return new Intl.NumberFormat("en-US", { style: "currency", currency: "USD" }).format(total / 100);
```
