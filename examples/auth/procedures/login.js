import db from "db";
import args from "args";
import { DUMMY_HASH, digest, findUserByEmail, normalizeEmail, startSession, verifyPassword } from "procedures/auth";

const WINDOW_MS = 15 * 60 * 1000;
const MAX_FAILURES = 5;
const email = normalizeEmail(args.body?.email);
const password = typeof args.body?.password === "string" ? args.body.password : "";
const key = digest(email);
const now = Date.now();
const attempts = db.findById(db.name, "login_attempts", key);
const open = attempts !== null && attempts.until > now ? attempts : null;
if (open !== null && open.failures >= MAX_FAILURES) {
    const retryAfter = String(Math.ceil((open.until - now) / 1000));
    return { status: 429, headers: { "retry-after": retryAfter }, body: { error: "too many attempts, try later" } };
}
const user = findUserByEmail(email);
const matches = verifyPassword(password, user?.passwordHash ?? DUMMY_HASH);
if (!matches || !user?.passwordHash) {
    db.save(db.name, "login_attempts", { _id: key, failures: (open?.failures ?? 0) + 1, until: open?.until ?? now + WINDOW_MS });
    return { status: 401, body: { error: "wrong email or password" } };
}
db.delete(db.name, "login_attempts", key);
return { status: 200, headers: { "set-cookie": startSession(user._id) }, body: { userId: user._id, email: user.email } };
