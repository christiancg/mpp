import { mkdir, readFile, writeFile } from "node:fs/promises";
import { basename, join } from "node:path";
import { STATE_FOLDER } from "./layout.js";

export const JS_CONFIG_FILE = "jsconfig.json";
export const TYPES_FOLDER = `${STATE_FOLDER}/types`;

const JS_CONFIG = {
    compilerOptions: {
        target: "esnext",
        module: "esnext",
        moduleResolution: "bundler",
        paths: { "procedures/*": ["./procedures/*.js"] },
    },
    include: ["procedures/*.js", `${TYPES_FOLDER}/*.d.ts`],
};

export async function prepareJsProject(root: string, declarations: string): Promise<void> {
    await copyDeclarations(root, declarations);
    await ensureJsConfig(root);
}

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

async function copyDeclarations(root: string, declarations: string): Promise<void> {
    const content = await readFile(declarations, "utf8");
    const folder = join(root, TYPES_FOLDER);
    const target = join(folder, basename(declarations));
    if ((await readFile(target, "utf8").catch(() => undefined)) === content) {
        return;
    }
    await mkdir(folder, { recursive: true });
    await writeFile(target, content);
}
