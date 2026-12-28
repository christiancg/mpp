import { mkdir, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { STATE_FOLDER } from "./layout.js";

export const JS_CONFIG_FILE = "jsconfig.json";
export const TYPES_FOLDER = `${STATE_FOLDER}/types`;
export const ARGS_TYPES_FOLDER = `${TYPES_FOLDER}/args`;
export const ARGS_DECLARATION = `${TYPES_FOLDER}/mpp-args.d.ts`;
export const RESOURCES_TYPES_FOLDER = `${TYPES_FOLDER}/resources`;
export const RESOURCES_DECLARATION = `${TYPES_FOLDER}/mpp-resources.d.ts`;

const JS_CONFIG = {
    compilerOptions: {
        target: "esnext",
        module: "esnext",
        moduleResolution: "bundler",
        checkJs: true,
        strict: false,
        types: [],
        paths: {
            "procedures/*": ["./procedures/*.js"],
            "shared/*": ["./shared/*.js"],
            args: [`./${ARGS_DECLARATION}`],
            resources: [`./${RESOURCES_DECLARATION}`],
        },
    },
    typeAcquisition: { enable: false },
    include: ["procedures/*.js", "shared/*.js", "resources/*.js", "tests/**/*.js", `${TYPES_FOLDER}/*.d.ts`],
};

const DECLARATION_SUFFIX = ".d.ts";

export async function prepareJsProject(root: string, declarationsFolder: string): Promise<void> {
    await copyDeclarations(root, declarationsFolder);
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

async function copyDeclarations(root: string, declarationsFolder: string): Promise<void> {
    const names = await declarationNames(declarationsFolder);
    const folder = join(root, TYPES_FOLDER);
    await mkdir(folder, { recursive: true });
    for (const name of names) {
        await copyIfChanged(join(declarationsFolder, name), join(folder, name));
    }
    for (const stale of (await declarationNames(folder)).filter((name) => !names.includes(name))) {
        await rm(join(folder, stale), { force: true });
    }
}

async function declarationNames(folder: string): Promise<string[]> {
    return (await readdir(folder)).filter((name) => name.endsWith(DECLARATION_SUFFIX)).sort();
}

async function copyIfChanged(source: string, target: string): Promise<void> {
    const content = await readFile(source, "utf8");
    if ((await readFile(target, "utf8").catch(() => undefined)) !== content) {
        await writeFile(target, content);
    }
}
