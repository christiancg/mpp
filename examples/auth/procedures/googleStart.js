import db from "db";
import resources from "resources";
import { digest, newToken } from "procedures/auth";

const google = resources.get("google");
const state = newToken();
const verifier = newToken();
const nonce = newToken();
db.save(db.name, "oauth_states", { _id: digest(state), verifier, nonce, expiresAt: Date.now() + 600000 });
const url = new URL(google.authorizeUrl);
url.search = new URLSearchParams({
    client_id: google.clientId,
    redirect_uri: google.redirectUri,
    response_type: "code",
    scope: "openid email profile",
    state,
    nonce,
    code_challenge: digest(verifier),
    code_challenge_method: "S256",
}).toString();
return {
    status: 302,
    headers: { location: url.href, "set-cookie": `oauth=${state}; Path=/; Max-Age=600; HttpOnly; Secure; SameSite=Lax` },
    body: null,
};
