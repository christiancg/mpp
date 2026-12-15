import args from "args";
import { createUser, hashPassword, normalizeEmail, startSession } from "procedures/auth";

const email = normalizeEmail(args.body?.email);
const password = args.body?.password;
if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || typeof password !== "string" || password.length < 10) {
    return { status: 400, body: { error: "an email and a password of at least 10 characters are required" } };
}
const userId = createUser(email, { passwordHash: hashPassword(password) });
if (userId === null) {
    return { status: 409, body: { error: "that email is already registered" } };
}
return { status: 201, headers: { "set-cookie": startSession(userId) }, body: { userId, email } };
