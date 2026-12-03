import { createHash } from "node:crypto";
import { mkdir, readFile, rename, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { STATE_FOLDER } from "./layout.js";

export type Version = number | string;

export interface BaseEntry {
    readonly version: Version;
    readonly hash: string;
}

export interface MirrorState {
    readonly connection: string;
    readonly project: string;
    readonly items: Readonly<Record<string, BaseEntry>>;
}

export class StateError extends Error {
    constructor(path: string, problem: string) {
        super(`${path}: ${problem}`);
        this.name = "StateError";
    }
}

const STATE_FILE = "state.json";
const IGNORE_FILE = ".gitignore";

export function statePath(root: string): string {
    return join(root, STATE_FOLDER, STATE_FILE);
}

export function sha256(content: Uint8Array): string {
    return createHash("sha256").update(content).digest("hex");
}

function isBaseEntry(value: unknown): value is BaseEntry {
    if (typeof value !== "object" || value === null) {
        return false;
    }
    const { version, hash } = value as Record<string, unknown>;
    return (typeof version === "number" || typeof version === "string") && typeof hash === "string";
}

function validated(path: string, parsed: unknown): MirrorState {
    if (typeof parsed !== "object" || parsed === null) {
        throw new StateError(path, "is not a JSON object");
    }
    const { connection, project, items } = parsed as Record<string, unknown>;
    if (typeof connection !== "string" || typeof project !== "string") {
        throw new StateError(path, "has no connection or project");
    }
    if (typeof items !== "object" || items === null || !Object.values(items).every(isBaseEntry)) {
        throw new StateError(path, "has a malformed items table");
    }
    return { connection, project, items: items as Record<string, BaseEntry> };
}

export async function readState(root: string): Promise<MirrorState | undefined> {
    const path = statePath(root);
    let text: string;
    try {
        text = await readFile(path, "utf8");
    } catch (failure) {
        if ((failure as NodeJS.ErrnoException).code === "ENOENT") {
            return undefined;
        }
        throw failure;
    }
    try {
        return validated(path, JSON.parse(text));
    } catch (failure) {
        if (failure instanceof StateError) {
            throw failure;
        }
        throw new StateError(path, `is not valid JSON (${(failure as Error).message})`);
    }
}

export async function writeState(root: string, state: MirrorState): Promise<void> {
    const folder = join(root, STATE_FOLDER);
    await mkdir(folder, { recursive: true });
    await writeFile(join(folder, IGNORE_FILE), "*\n");
    const sorted = Object.fromEntries(Object.entries(state.items).sort(([left], [right]) => left.localeCompare(right)));
    const path = statePath(root);
    const temporary = `${path}.${process.pid}.tmp`;
    await writeFile(temporary, `${JSON.stringify({ ...state, items: sorted }, undefined, 4)}\n`);
    await replaceFile(temporary, path);
}

const BUSY_CODES = new Set(["EPERM", "EBUSY", "EACCES"]);
const REPLACE_ATTEMPTS = 20;
const REPLACE_BACKOFF_MS = 10;

export async function replaceFile(
    from: string,
    to: string,
    move: (from: string, to: string) => Promise<void> = rename,
): Promise<void> {
    for (let attempt = 1; ; attempt += 1) {
        try {
            await move(from, to);
            return;
        } catch (failure) {
            const code = (failure as NodeJS.ErrnoException).code ?? "";
            if (!BUSY_CODES.has(code) || attempt >= REPLACE_ATTEMPTS) {
                await rm(from, { force: true });
                throw failure;
            }
            await new Promise((resolve) => setTimeout(resolve, Math.min(REPLACE_BACKOFF_MS * attempt, 100)));
        }
    }
}

export async function updateState(
    root: string,
    fallback: MirrorState,
    changes: ReadonlyMap<string, BaseEntry | undefined>,
): Promise<MirrorState> {
    const current = (await readState(root)) ?? fallback;
    const items = { ...current.items };
    for (const [path, entry] of changes) {
        if (entry === undefined) {
            Reflect.deleteProperty(items, path);
        } else {
            items[path] = entry;
        }
    }
    const state = { ...current, items };
    await writeState(root, state);
    return state;
}
