import { encodeIndexes, prettyJson } from "./codecs.js";
import { ItemKind, type MirrorItem } from "./layout.js";

const PROCEDURE_TEMPLATE = `import db from "db";
import args from "args";

return { project: db.name, args };
`;

export function templateFor(item: MirrorItem, procedureName: string): string {
    switch (item.kind) {
        case ItemKind.PROCEDURE:
            return PROCEDURE_TEMPLATE;
        case ItemKind.ENTRYPOINT:
            return prettyJson({ name: item.name, method: "GET", path: `/${item.name}`, procedureName });
        case ItemKind.MIDDLEWARE:
            return prettyJson({ name: item.name, phase: "INGRESS", order: 0, procedureName });
        case ItemKind.STATIC_MOUNT:
            return prettyJson({ name: item.name, pathPrefix: "/", directory: "/public", indexFile: "index.html" });
        case ItemKind.SCHEDULE:
            return prettyJson({ name: item.name, procedureName, intervalMs: 60_000 });
        case ItemKind.TRIGGER:
            return prettyJson({ name: item.name, procedureName, events: ["CREATED", "UPDATED"] });
        case ItemKind.SCHEMA:
            return prettyJson({ type: "object", properties: {} });
        case ItemKind.INDEXES:
            return encodeIndexes([]);
        default:
            return prettyJson({ _id: item.name });
    }
}
