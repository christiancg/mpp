import args from "args";
import { next, reject } from "middleware";
import { currentSession } from "procedures/auth";

const session = currentSession(args.headers);
if (session === null) {
    reject(401, { error: "sign in first" }, { "www-authenticate": "Bearer" });
} else {
    next({ locals: { userId: session.userId } });
}
