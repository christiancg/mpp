import { join } from "node:path";

const CLIENT_SOURCES = join(import.meta.dirname, "..", "..", "typescript", "src");

export const clientAliases = [
    { find: /^mpp-client\/internal\/(.*)\.js$/, replacement: join(CLIENT_SOURCES, "internal", "$1.ts") },
    { find: /^mpp-client$/, replacement: join(CLIENT_SOURCES, "index.ts") },
];
