import db from "db";
import args from "args";
import resources from "resources";

const mail = resources.get("mail");
const res = await fetch(mail.url, {
    method: "POST",
    headers: { authorization: `Bearer ${resources.get("mailApiKey")}`, "content-type": "application/json" },
    body: JSON.stringify({ from: mail.from, to: args.document.to, subject: args.document.subject, text: args.document.text }),
    signal: AbortSignal.timeout(10000),
});
if (!res.ok) {
    throw new Error(`the mail provider answered ${res.status}`);
}
db.delete(db.name, "outbox", args.id);
