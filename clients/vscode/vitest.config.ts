import { defineConfig } from "vitest/config";
import { clientAliases } from "./scripts/client-aliases.ts";

export default defineConfig({
    resolve: { alias: clientAliases },
    test: {
        include: ["test/unit/**/*.test.ts", "test/structure/**/*.test.ts"],
        coverage: {
            provider: "v8",
            include: ["src/core/**/*.ts"],
            reporter: ["text-summary", "html", "json-summary"],
            thresholds: { lines: 95, statements: 95, functions: 95, branches: 90 },
        },
    },
});
