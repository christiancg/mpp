import { readFile } from "node:fs/promises";
import { basename, sep } from "node:path";
import * as vscode from "vscode";
import { discoverTests } from "../core/testing/discovery.js";
import { pathKey } from "../core/testing/report.js";
import { isTestFile, listTestFiles, TESTS_FOLDER } from "../core/testing/test-files.js";
import type { Mirror, Mirrors } from "./mirrors.js";

export interface TestFile {
    readonly mirror: Mirror;
    readonly relativePath: string;
    readonly uri: vscode.Uri;
    readonly item: vscode.TestItem;
}

export type TestNode =
    | { readonly kind: "mirror"; readonly mirror: Mirror }
    | { readonly kind: "file"; readonly file: TestFile }
    | { readonly kind: "test"; readonly file: TestFile; readonly path: readonly string[] };

function rangeAt(line: number | undefined): vscode.Range | undefined {
    return line === undefined || line < 1 ? undefined : new vscode.Range(line - 1, 0, line - 1, 0);
}

export class TestTree {
    readonly #controller: vscode.TestController;
    readonly #mirrors: Mirrors;
    readonly #nodes = new WeakMap<vscode.TestItem, TestNode>();
    readonly #files = new Map<string, TestFile>();

    constructor(controller: vscode.TestController, mirrors: Mirrors) {
        this.#controller = controller;
        this.#mirrors = mirrors;
    }

    nodeOf(item: vscode.TestItem): TestNode | undefined {
        return this.#nodes.get(item);
    }

    roots(): vscode.TestItem[] {
        const roots: vscode.TestItem[] = [];
        this.#controller.items.forEach((item) => roots.push(item));
        return roots;
    }

    filesOf(root: string): TestFile[] {
        return [...this.#files.values()]
            .filter((file) => file.mirror.root === root)
            .sort((a, b) => a.relativePath.localeCompare(b.relativePath));
    }

    fileOf(uri: vscode.Uri): TestFile | undefined {
        return this.#files.get(uri.fsPath);
    }

    async refresh(): Promise<void> {
        const mirrors = this.#mirrors.all();
        const roots = new Set(mirrors.map((mirror) => mirror.root));
        for (const file of [...this.#files.values()].filter((known) => !roots.has(known.mirror.root))) {
            this.#forget(file);
        }
        for (const mirror of mirrors) {
            await this.#scan(mirror);
        }
    }

    async adopt(mirror: Mirror): Promise<void> {
        if (this.filesOf(mirror.root).length === 0) {
            await this.#scan(mirror);
        }
    }

    async #scan(mirror: Mirror): Promise<void> {
        const found = await listTestFiles(mirror.root);
        for (const file of this.filesOf(mirror.root).filter((known) => !found.includes(known.relativePath))) {
            this.#forget(file);
        }
        for (const relativePath of found) {
            await this.update(this.#mirrors.uriOf(mirror, relativePath));
        }
    }

    async update(uri: vscode.Uri, text?: string): Promise<void> {
        const mirror = this.#mirrors.mirrorOf(uri);
        const relativePath = mirror === undefined ? undefined : this.#mirrors.relativePath(mirror, uri);
        if (mirror === undefined || relativePath === undefined || !isTestFile(relativePath)) {
            return;
        }
        const source = text ?? (await TestTree.sourceOf(uri));
        if (source === undefined) {
            this.remove(uri);
            return;
        }
        const file = this.#fileFor(mirror, relativePath, uri);
        this.#discover(file, source);
    }

    remove(uri: vscode.Uri): void {
        const prefix = uri.fsPath + sep;
        for (const file of [...this.#files.values()]) {
            if (file.uri.fsPath === uri.fsPath || file.uri.fsPath.startsWith(prefix)) {
                this.#forget(file);
            }
        }
    }

    itemFor(file: TestFile, path: readonly string[], line: number | undefined): vscode.TestItem {
        let parent = file.item;
        path.forEach((name, index) => {
            const known = parent.children.get(name);
            const item = known ?? this.#testItem(file, path.slice(0, index + 1), undefined);
            if (known === undefined) {
                parent.children.add(item);
            }
            if (index === path.length - 1 && item.range === undefined) {
                item.range = rangeAt(line);
            }
            parent = item;
        });
        return parent;
    }

    static async sourceOf(uri: vscode.Uri): Promise<string | undefined> {
        const open = vscode.workspace.textDocuments.find((document) => document.uri.fsPath === uri.fsPath);
        return open?.getText() ?? (await readFile(uri.fsPath, "utf8").catch(() => undefined));
    }

    #discover(file: TestFile, source: string): void {
        const byPath = new Map<string, vscode.TestItem>();
        const top: vscode.TestItem[] = [];
        for (const found of discoverTests(source)) {
            const item = this.#testItem(file, found.path, found.line);
            const parent = byPath.get(pathKey(found.path.slice(0, -1)));
            if (parent === undefined) {
                top.push(item);
            } else {
                parent.children.add(item);
            }
            byPath.set(pathKey(found.path), item);
        }
        file.item.children.replace(top);
    }

    #testItem(file: TestFile, path: readonly string[], line: number | undefined): vscode.TestItem {
        const name = path[path.length - 1] ?? "";
        const item = this.#controller.createTestItem(name, name, file.uri);
        item.range = rangeAt(line);
        item.sortText = `${String(line ?? Number.MAX_SAFE_INTEGER).padStart(16, "0")} ${name}`;
        this.#nodes.set(item, { kind: "test", file, path: [...path] });
        return item;
    }

    #fileFor(mirror: Mirror, relativePath: string, uri: vscode.Uri): TestFile {
        const known = this.#files.get(uri.fsPath);
        if (known !== undefined) {
            return known;
        }
        const root = this.#rootFor(mirror);
        const label = relativePath.slice(TESTS_FOLDER.length + 1);
        const item = this.#controller.createTestItem(uri.toString(), label, uri);
        const file = { mirror, relativePath, uri, item };
        this.#nodes.set(item, { kind: "file", file });
        this.#files.set(uri.fsPath, file);
        root.children.add(item);
        return file;
    }

    #rootFor(mirror: Mirror): vscode.TestItem {
        const known = this.#controller.items.get(mirror.root);
        if (known !== undefined) {
            return known;
        }
        const label = `${mirror.state.project} (${mirror.state.connection})`;
        const item = this.#controller.createTestItem(mirror.root, label, vscode.Uri.file(mirror.root));
        item.description = basename(mirror.root);
        this.#nodes.set(item, { kind: "mirror", mirror });
        this.#controller.items.add(item);
        return item;
    }

    #forget(file: TestFile): void {
        this.#files.delete(file.uri.fsPath);
        const root = this.#controller.items.get(file.mirror.root);
        root?.children.delete(file.item.id);
        if (root?.children.size === 0) {
            this.#controller.items.delete(file.mirror.root);
        }
    }
}
