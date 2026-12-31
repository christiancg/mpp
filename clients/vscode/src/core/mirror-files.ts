import { readdir, readFile, writeFile } from "node:fs/promises";
import { isIdentifier } from "./layout.js";

export async function namesIn(folder: string, suffix: string): Promise<string[]> {
    const entries = await readdir(folder, { withFileTypes: true }).catch(() => []);
    return entries
        .filter((entry) => (suffix === "" ? entry.isDirectory() : entry.isFile() && entry.name.endsWith(suffix)))
        .map((entry) => entry.name.slice(0, entry.name.length - suffix.length))
        .filter(isIdentifier)
        .sort();
}

export async function readDefinition(path: string): Promise<Readonly<Record<string, unknown>> | undefined> {
    try {
        const parsed: unknown = JSON.parse(await readFile(path, "utf8"));
        return typeof parsed === "object" && parsed !== null && !Array.isArray(parsed)
            ? (parsed as Record<string, unknown>)
            : undefined;
    } catch {
        return undefined;
    }
}

export async function writeIfChanged(path: string, content: string): Promise<void> {
    if ((await readFile(path, "utf8").catch(() => undefined)) !== content) {
        await writeFile(path, content);
    }
}
