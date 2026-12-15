import db from "db";

const now = Date.now();
const before = (field) => ({ fieldOperatorType: "SMALLER_THAN", field, value: now });
return {
    sessions: db.deleteWhere(db.name, "sessions", before("expiresAt")),
    resets: db.deleteWhere(db.name, "password_resets", before("expiresAt")),
    attempts: db.deleteWhere(db.name, "login_attempts", before("until")),
    oauthStates: db.deleteWhere(db.name, "oauth_states", before("expiresAt")),
};
