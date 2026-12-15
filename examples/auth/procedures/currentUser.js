import db from "db";
import args from "args";

const user = db.findById(db.name, "users", args.locals.userId);
return { userId: user._id, email: user.email, name: user.name ?? null };
