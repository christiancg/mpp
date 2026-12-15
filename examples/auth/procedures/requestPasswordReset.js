import db from "db";
import args from "args";
import resources from "resources";
import { digest, findUserByEmail, newToken, normalizeEmail } from "procedures/auth";

const user = findUserByEmail(normalizeEmail(args.body?.email));
if (user !== null) {
    const token = newToken();
    db.save(db.name, "password_resets", { _id: digest(token), userId: user._id, expiresAt: Date.now() + 3600000 });
    const { resetPage } = resources.get("mail");
    const link = `${resetPage}?token=${token}`;
    db.save(db.name, "outbox", { to: user.email, subject: "Reset your password", text: `Choose a new password: ${link}` });
}
return { status: 202, body: null };
