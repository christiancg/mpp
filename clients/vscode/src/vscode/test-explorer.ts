import { randomUUID } from "node:crypto";
import * as vscode from "vscode";
import { testLaunchConfiguration } from "../core/debug/debug-configuration.js";
import { NOT_RUN_MESSAGE } from "../core/debug/debug-adapter-core.js";
import { LAUNCH_OUTCOMES } from "../core/debug/launch-outcomes.js";
import { SourceMap } from "../core/debug/source-map.js";
import { fullName, logsFor, unclaimedLogs, type TestEntry } from "../core/testing/report.js";
import {
    describeOutcome,
    failureOutcome,
    patternsOf,
    runTestFile,
    type FileOutcome,
    type FileReport,
    type TestSelection,
} from "../core/testing/runner.js";
import { TEST_FILE_GLOB, TESTS_FOLDER } from "../core/testing/test-files.js";
import { MAIN_MODULE, onePerPath, verdictOf, type FailureMessage } from "../core/testing/verdicts.js";
import type { ConnectionStore } from "./connection-store.js";
import type { MirrorCommands } from "./mirror-commands.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import { TestTree, type TestFile } from "./test-tree.js";

export type RanFile = FileOutcome & { readonly file: string };

export interface TestingApi {
    readonly controller: vscode.TestController;
    lastRun(): readonly RanFile[];
    run(include?: readonly vscode.TestItem[], debug?: boolean): Promise<readonly RanFile[]>;
    refresh(): Promise<void>;
}

interface Planned {
    readonly file: TestFile;
    selection: TestSelection[] | undefined;
    readonly items: vscode.TestItem[];
}

function withDescendants(items: readonly vscode.TestItem[]): vscode.TestItem[] {
    const found: vscode.TestItem[] = [];
    const visit = (item: vscode.TestItem): void => {
        found.push(item);
        item.children.forEach(visit);
    };
    items.forEach(visit);
    return found;
}

function lines(text: readonly string[]): string {
    return `${text.join("\r\n")}\r\n`;
}

export class TestExplorer implements vscode.Disposable, TestingApi {
    readonly controller = vscode.tests.createTestController("mpp", "MPP");
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #commands: MirrorCommands;
    readonly #tree: TestTree;
    readonly #profiles: Record<"run" | "debug", vscode.TestRunProfile>;
    readonly #disposables: vscode.Disposable[] = [];
    #lastRun: readonly RanFile[] = [];

    constructor(connections: ConnectionStore, mirrors: Mirrors, commands: MirrorCommands) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#commands = commands;
        this.#tree = new TestTree(this.controller, mirrors);
        this.controller.refreshHandler = () => this.refresh();
        this.#profiles = {
            run: this.controller.createRunProfile(
                "Run",
                vscode.TestRunProfileKind.Run,
                (request, token) => this.#execute(request, token, false),
                true,
            ),
            debug: this.controller.createRunProfile(
                "Debug",
                vscode.TestRunProfileKind.Debug,
                (request, token) => this.#execute(request, token, true),
                true,
            ),
        };
        const watcher = vscode.workspace.createFileSystemWatcher(TEST_FILE_GLOB, false, false, true);
        const deletions = vscode.workspace.createFileSystemWatcher(`**/${TESTS_FOLDER}/**`, true, true, false);
        this.#disposables.push(
            watcher,
            deletions,
            watcher.onDidCreate((uri) => void this.#tree.update(uri)),
            watcher.onDidChange((uri) => void this.#tree.update(uri)),
            deletions.onDidDelete((uri) => {
                this.#tree.remove(uri);
            }),
            vscode.workspace.onDidChangeTextDocument((event) => {
                void this.#tree.update(event.document.uri, event.document.getText());
            }),
            mirrors.onDidChange((mirror) => {
                void (mirror === undefined ? this.refresh() : this.#tree.adopt(mirror));
            }),
            vscode.debug.onDidTerminateDebugSession((session) => {
                const launchId: unknown = session.configuration.launchId;
                if (typeof launchId === "string") {
                    LAUNCH_OUTCOMES.settle(launchId, failureOutcome(new Error(NOT_RUN_MESSAGE), 0));
                }
            }),
        );
    }

    lastRun(): readonly RanFile[] {
        return this.#lastRun;
    }

    refresh(): Promise<void> {
        return this.#tree.refresh();
    }

    async run(include?: readonly vscode.TestItem[], debug = false): Promise<readonly RanFile[]> {
        const source = new vscode.CancellationTokenSource();
        try {
            const profile = debug ? this.#profiles.debug : this.#profiles.run;
            await this.#execute(new vscode.TestRunRequest(include, undefined, profile), source.token, debug);
            return this.#lastRun;
        } finally {
            source.dispose();
        }
    }

    dispose(): void {
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
        this.controller.dispose();
    }

    async #execute(request: vscode.TestRunRequest, token: vscode.CancellationToken, debug: boolean): Promise<void> {
        const run = this.controller.createTestRun(request);
        const ran: RanFile[] = [];
        const cancelled = (): boolean => token.isCancellationRequested;
        try {
            const plan = this.#plan(request);
            plan.forEach((planned) => {
                planned.items.forEach((item) => {
                    run.enqueued(item);
                });
            });
            for (const { mirror, files } of this.#byMirror(plan)) {
                if (cancelled()) {
                    break;
                }
                await this.#prepare(run, mirror, files, debug);
                for (const planned of files) {
                    if (cancelled()) {
                        break;
                    }
                    planned.items.forEach((item) => {
                        run.started(item);
                    });
                    const outcome = debug ? await this.#debug(planned) : await this.#run(planned);
                    this.#report(run, planned, outcome);
                    ran.push({ ...outcome, file: planned.file.relativePath });
                }
            }
        } finally {
            this.#lastRun = ran;
            run.end();
        }
    }

    #plan(request: vscode.TestRunRequest): Planned[] {
        const planned = new Map<string, Planned>();
        const add = (file: TestFile, item: vscode.TestItem, selection: TestSelection | undefined): void => {
            const known = planned.get(file.uri.fsPath) ?? { file, selection: [], items: [] };
            known.items.push(item);
            if (selection === undefined) {
                known.selection = undefined;
            } else {
                known.selection?.push(selection);
            }
            planned.set(file.uri.fsPath, known);
        };
        for (const item of request.include ?? this.#tree.roots()) {
            const node = this.#tree.nodeOf(item);
            if (node?.kind === "mirror") {
                this.#tree.filesOf(node.mirror.root).forEach((file) => {
                    add(file, file.item, undefined);
                });
            } else if (node?.kind === "file") {
                add(node.file, item, undefined);
            } else if (node?.kind === "test") {
                add(node.file, item, { path: node.path, withChildren: item.children.size > 0 });
            }
        }
        return [...planned.values()];
    }

    #byMirror(plan: readonly Planned[]): { readonly mirror: Mirror; readonly files: Planned[] }[] {
        const groups = new Map<string, { readonly mirror: Mirror; readonly files: Planned[] }>();
        for (const planned of plan) {
            const root = planned.file.mirror.root;
            const current = this.#mirrors.all().find((known) => known.root === root) ?? planned.file.mirror;
            const group = groups.get(root) ?? { mirror: current, files: [] };
            group.files.push(planned);
            groups.set(root, group);
        }
        return [...groups.values()];
    }

    async #prepare(run: vscode.TestRun, mirror: Mirror, files: readonly Planned[], debug: boolean): Promise<void> {
        if (debug) {
            for (const document of vscode.workspace.textDocuments) {
                if (document.isDirty && files.some((planned) => planned.file.uri.fsPath === document.uri.fsPath)) {
                    await document.save();
                }
            }
        }
        await this.#commands.flush(mirror);
        if (await this.#mirrors.hasLocalChanges(mirror).catch(() => false)) {
            run.appendOutput(
                lines([
                    `${mirror.state.project}: the mirror has local changes that are not pushed; ` +
                        "the tests ran against the server's copy",
                ]),
            );
        }
    }

    async #run(planned: Planned): Promise<FileOutcome> {
        const { mirror, uri } = planned.file;
        const started = Date.now();
        try {
            const source = await TestTree.sourceOf(uri);
            if (source === undefined) {
                return failureOutcome(new Error(`${planned.file.relativePath} cannot be read`), Date.now() - started);
            }
            return await this.#connections.use(mirror.state.connection, (client) =>
                runTestFile(client.project(mirror.state.project), source, planned.selection),
            );
        } catch (failure) {
            return failureOutcome(failure, Date.now() - started);
        }
    }

    async #debug(planned: Planned): Promise<FileOutcome> {
        const { mirror } = planned.file;
        const launchId = randomUUID();
        const outcome = LAUNCH_OUTCOMES.expect(launchId);
        const configuration = testLaunchConfiguration(
            { root: mirror.root, connection: mirror.state.connection, project: mirror.state.project },
            planned.file.relativePath,
            patternsOf(planned.selection),
            launchId,
        );
        try {
            const folder = vscode.workspace.getWorkspaceFolder(vscode.Uri.file(mirror.root));
            const started = await vscode.debug.startDebugging(
                folder,
                configuration as unknown as vscode.DebugConfiguration,
            );
            if (!started) {
                LAUNCH_OUTCOMES.settle(launchId, failureOutcome(new Error("the debug session did not start"), 0));
            }
        } catch (failure) {
            LAUNCH_OUTCOMES.settle(launchId, failureOutcome(failure, 0));
        }
        try {
            return await outcome;
        } finally {
            LAUNCH_OUTCOMES.forget(launchId);
        }
    }

    #report(run: vscode.TestRun, planned: Planned, outcome: FileOutcome): void {
        const { file } = planned;
        run.appendOutput(lines(describeOutcome(outcome, file.relativePath).split("\n")));
        if (outcome.kind === "error") {
            const message = new vscode.TestMessage(outcome.message);
            message.location = new vscode.Location(file.uri, new vscode.Position(0, 0));
            withDescendants(planned.items).forEach((item) => {
                run.errored(item, message, outcome.durationMs);
            });
            return;
        }
        if (outcome.report.tests.length === 0) {
            planned.items.forEach((item) => {
                run.skipped(item);
            });
        }
        for (const entry of onePerPath(outcome.report.tests)) {
            this.#reportEntry(run, file, outcome, entry);
        }
        const fileLogs = unclaimedLogs(outcome.report.tests, outcome.logs, outcome.report.logLinesEmitted);
        if (fileLogs.length > 0) {
            run.appendOutput(lines(fileLogs), undefined, file.item);
        }
    }

    #reportEntry(run: vscode.TestRun, file: TestFile, outcome: FileReport, entry: TestEntry): void {
        const item = this.#tree.itemFor(file, entry.path, entry.line);
        const location = item.range === undefined ? undefined : new vscode.Location(file.uri, item.range);
        const verdict = verdictOf(entry);
        switch (verdict.kind) {
            case "passed":
                run.passed(item, entry.durationMs);
                break;
            case "failed":
                run.failed(item, this.#message(file, verdict.message), entry.durationMs);
                break;
            case "errored":
                run.errored(item, this.#message(file, verdict.message), entry.durationMs);
                break;
            case "skipped":
                run.skipped(item);
                if (verdict.note !== undefined) {
                    run.appendOutput(lines([`${fullName(entry.path)}: ${verdict.note}`]), location, item);
                }
        }
        const slice = logsFor(entry, outcome.logs, outcome.report.logLinesEmitted);
        const dropped = slice.truncated ? ["(earlier log lines of this test were dropped by the server)"] : [];
        if (slice.lines.length > 0 || dropped.length > 0) {
            run.appendOutput(lines([...dropped, ...slice.lines]), location, item);
        }
    }

    #message(file: TestFile, failure: FailureMessage): vscode.TestMessage {
        const message =
            failure.expected !== undefined && failure.actual !== undefined
                ? vscode.TestMessage.diff(failure.text, failure.expected, failure.actual)
                : new vscode.TestMessage(failure.text);
        if (failure.line !== undefined) {
            message.location = new vscode.Location(file.uri, new vscode.Position(Math.max(0, failure.line - 1), 0));
        }
        const sources = new SourceMap(file.mirror.root);
        message.stackTrace = failure.frames.map((frame) => {
            const path = frame.module === MAIN_MODULE ? file.uri.fsPath : sources.localPathOfModule(frame.module);
            return new vscode.TestMessageStackFrame(
                frame.label,
                path === undefined ? undefined : vscode.Uri.file(path),
                new vscode.Position(Math.max(0, frame.line - 1), Math.max(0, frame.column - 1)),
            );
        });
        return message;
    }
}
