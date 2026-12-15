import db from "db";
import args from "args";
import { digest, sessionToken } from "procedures/auth";

const token = sessionToken(args.headers);
if (token !== null) {
    db.delete(db.name, "sessions", digest(token));
}
return { status: 204, headers: { "set-cookie": "sid=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Lax" }, body: null };
