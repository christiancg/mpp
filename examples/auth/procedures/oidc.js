function decode(part) {
    return JSON.parse(Buffer.from(part, "base64url").toString());
}

export async function verifyIdToken(idToken, provider) {
    const [head, body, signature] = idToken.split(".");
    const header = decode(head);
    const jwks = await (await fetch(provider.jwksUrl, { signal: AbortSignal.timeout(5000) })).json();
    const jwk = jwks.keys.find((key) => key.kid === header.kid);
    if (header.alg !== "RS256" || jwk === undefined) {
        return null;
    }
    const algorithm = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
    const key = await crypto.subtle.importKey("jwk", jwk, algorithm, false, ["verify"]);
    const signed = new TextEncoder().encode(`${head}.${body}`);
    if (!(await crypto.subtle.verify(algorithm, key, Buffer.from(signature, "base64url"), signed))) {
        return null;
    }
    const claims = decode(body);
    const current = claims.exp * 1000 > Date.now();
    return current && claims.iss === provider.issuer && claims.aud === provider.clientId ? claims : null;
}
