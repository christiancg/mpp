import { readdir } from "node:fs/promises";
import { join, relative } from "node:path";
import { normalizePath } from "../layout.js";
import { sha256 } from "../state.js";

export const TESTS_FOLDER = "tests";
export const TEST_FILE_SUFFIX = ".test.js";
export const TEST_FILE_GLOB = `**/${TESTS_FOLDER}/**/*${TEST_FILE_SUFFIX}`;

function segmentsOf(relativePath: string): string[] {
    return normalizePath(relativePath).split("/");
}

export function isUnderTests(relativePath: string): boolean {
    const segments = segmentsOf(relativePath);
    return segments.length > 1 && segments[0] === TESTS_FOLDER && !segments.includes("..");
}

export function isTestFile(relativePath: string): boolean {
    return isUnderTests(relativePath) && normalizePath(relativePath).endsWith(TEST_FILE_SUFFIX);
}

export async function listTestFiles(root: string): Promise<string[]> {
    const entries = await readdir(join(root, TESTS_FOLDER), { recursive: true, withFileTypes: true }).catch(() => []);
    return entries
        .filter((entry) => entry.isFile())
        .map((entry) => normalizePath(relative(root, join(entry.parentPath, entry.name))))
        .filter(isTestFile)
        .sort();
}

export function scriptHash(source: string): string {
    return sha256(new TextEncoder().encode(source));
}
