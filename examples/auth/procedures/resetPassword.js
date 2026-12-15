import db from "db";
import args from "args";
import { digest, hashPassword } from "procedures/auth";

const token = args.body?.token;
const password = args.body?.password;
const reset = typeof token === "string" ? db.findById(db.name, "password_resets", digest(token)) : null;
if (reset === null || reset.expiresAt < Date.now()) {
    return { status: 400, body: { error: "this link has expired, ask for a new one" } };
}
if (typeof password !== "string" || password.length < 10) {
    return { status: 400, body: { error: "a password of at least 10 characters is required" } };
}
const passwordHash = hashPassword(password);
db.transaction(() => {
    const user = db.findById(db.name, "users", reset.userId);
    db.save(db.name, "users", { ...user, passwordHash });
    db.delete(db.name, "password_resets", reset._id);
    db.deleteWhere(db.name, "sessions", { fieldOperatorType: "EQUALS", field: "userId", value: user._id });
});
return { status: 204, body: null };
