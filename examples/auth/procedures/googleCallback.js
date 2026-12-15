import db from "db";
import args from "args";
import resources from "resources";
import { verifyIdToken } from "procedures/oidc";
import { cookie, createUser, digest, findUserByEmail, normalizeEmail, startSession } from "procedures/auth";

const google = resources.get("google");
const { state, code } = args.query;
const pending = typeof state === "string" ? db.findById(db.name, "oauth_states", digest(state)) : null;
if (pending === null || pending.expiresAt < Date.now() || cookie(args.headers, "oauth") !== state || typeof code !== "string") {
    return { status: 400, body: { error: "this sign-in has expired, start again" } };
}
db.delete(db.name, "oauth_states", pending._id);
const res = await fetch(google.tokenUrl, {
    method: "POST",
    body: new URLSearchParams({
        grant_type: "authorization_code",
        code,
        redirect_uri: google.redirectUri,
        client_id: google.clientId,
        client_secret: resources.get("googleClientSecret"),
        code_verifier: pending.verifier,
    }),
    signal: AbortSignal.timeout(5000),
});
if (!res.ok) {
    return { status: 502, body: { error: "the provider refused the sign-in" } };
}
const { id_token: idToken } = await res.json();
const claims = await verifyIdToken(idToken, google);
if (claims === null || claims.nonce !== pending.nonce || claims.email_verified !== true) {
    return { status: 400, body: { error: "the provider did not confirm this email" } };
}
const email = normalizeEmail(claims.email);
const userId = findUserByEmail(email)?._id ?? createUser(email, { name: claims.name ?? null }) ?? findUserByEmail(email)._id;
return {
    status: 302,
    headers: { location: google.afterSignIn, "set-cookie": [startSession(userId), "oauth=; Path=/; Max-Age=0"] },
    body: null,
};
