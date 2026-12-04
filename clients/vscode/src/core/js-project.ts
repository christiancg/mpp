import { writeFile } from "node:fs/promises";
import { join } from "node:path";

export const JS_CONFIG_FILE = "jsconfig.json";

const JS_CONFIG = {
    compilerOptions: {
        target: "esnext",
        module: "esnext",
        moduleResolution: "bundler",
        paths: { "procedures/*": ["./procedures/*.js"] },
    },
    include: ["procedures/*.js"],
};

export async function ensureJsConfig(root: string): Promise<boolean> {
    try {
        await writeFile(join(root, JS_CONFIG_FILE), `${JSON.stringify(JS_CONFIG, undefined, 4)}\n`, { flag: "wx" });
        return true;
    } catch (failure) {
        if ((failure as NodeJS.ErrnoException).code === "EEXIST") {
            return false;
        }
        throw failure;
    }
}
