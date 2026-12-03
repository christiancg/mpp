import { defineConfig } from "vitest/config";
import { clientAliases } from "./scripts/client-aliases.ts";

export default defineConfig({
    resolve: { alias: clientAliases },
    test: {
        include: ["test/it/**/*.it.test.ts"],
        testTimeout: 120_000,
        hookTimeout: 180_000,
        fileParallelism: false,
    },
});
