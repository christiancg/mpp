import crypto from "crypto";
import db from "db";

const SCRYPT = { N: 16384, r: 8, p: 5 };
const SESSION_SECONDS = 30 * 86400;
export const DUMMY_HASH = "scrypt$-n7zV5t89b1EyspoW21ZrA$KR4qkRfdNehIoH6SEmerLgLGOBuw61gsSJlH9jA_4qo";

export function digest(value) {
    return crypto.createHash("sha256").update(value).digest("base64url");
}

export function newToken() {
    return crypto.randomBytes(32).toString("base64url");
}

export function normalizeEmail(email) {
    return typeof email === "string" ? email.trim().toLowerCase() : "";
}

export function hashPassword(password) {
    const salt = crypto.randomBytes(16);
    const hash = crypto.scryptSync(password, salt, 32, SCRYPT);
    return `scrypt$${salt.toString("base64url")}$${hash.toString("base64url")}`;
}

export function verifyPassword(password, stored) {
    const [, salt, hash] = stored.split("$");
    const expected = Buffer.from(hash, "base64url");
    const actual = crypto.scryptSync(password, Buffer.from(salt, "base64url"), expected.length, SCRYPT);
    return crypto.timingSafeEqual(actual, expected);
}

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

export function findUserByEmail(email) {
    const link = db.findById(db.name, "emails", digest(email));
    return link === null ? null : db.findById(db.name, "users", link.userId);
}

export function startSession(userId) {
    const token = newToken();
    db.save(db.name, "sessions", { _id: digest(token), userId, expiresAt: Date.now() + SESSION_SECONDS * 1000 });
    return `sid=${token}; Path=/; Max-Age=${SESSION_SECONDS}; HttpOnly; Secure; SameSite=Lax`;
}

export function cookie(headers, name) {
    return new RegExp(`(?:^|;\\s*)${name}=([^;]+)`).exec(headers.cookie ?? "")?.[1] ?? null;
}

export function sessionToken(headers) {
    return /^Bearer (\S+)$/.exec(headers.authorization ?? "")?.[1] ?? cookie(headers, "sid");
}

export function currentSession(headers) {
    const token = sessionToken(headers);
    const session = token === null ? null : db.findById(db.name, "sessions", digest(token));
    return session !== null && session.expiresAt > Date.now() ? session : null;
}
