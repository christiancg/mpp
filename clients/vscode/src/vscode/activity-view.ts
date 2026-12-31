import {
    AuthenticationError,
    ConnectionLostError,
    ForbiddenError,
    NotFoundError,
    ServerClosedConnectionError,
    Order,
    TransactionDecision,
    TriggerRunDecision,
    TriggerRunStatus,
    type TransactionInfo,
    type ListenEndedError,
    type MppClient,
    type ScriptRun,
    type Subscription,
    type TriggerRun,
} from "mpp-client";
import * as vscode from "vscode";
import {
    ACTIVITY_LIMIT,
    RUN_STARTED_FIELD,
    runDescription,
    runDetails,
    runFailed,
    runLabel,
    runRowOf,
    type RunRow,
} from "../core/activity.js";
import { SCRIPT_RUNS_COLLECTION } from "../core/catalogue.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";

export type ActivityNode =
    | { readonly type: "run"; readonly row: RunRow }
    | { readonly type: "section"; readonly label: string; readonly nodes: readonly ActivityNode[] }
    | { readonly type: "running"; readonly run: ScriptRun }
    | { readonly type: "deadLettered"; readonly run: TriggerRun }
    | { readonly type: "transaction"; readonly transaction: TransactionInfo }
    | { readonly type: "message"; readonly text: string };

export type DeadLetteredNode = Extract<ActivityNode, { type: "deadLettered" }>;

type SectionNode = Extract<ActivityNode, { type: "section" }>;

const RETRY_MS = 10_000;

function transactionItem(transaction: TransactionInfo): vscode.TreeItem {
    const coordinator = transaction.coordinator ?? "unknown coordinator";
    const reachable = transaction.coordinatorReachable ? "" : " (unreachable)";
    return Object.assign(new vscode.TreeItem(transaction.transactionId), {
        description: `${coordinator}${reachable} · ${Math.round(transaction.ageMs / 1000)} s`,
        tooltip: `participants: ${transaction.participants.join(", ")}`,
        contextValue: "inDoubtTransaction",
        iconPath: new vscode.ThemeIcon("warning"),
    });
}

function endsEverySection(failure: unknown): boolean {
    return (
        failure instanceof ForbiddenError ||
        failure instanceof AuthenticationError ||
        failure instanceof ConnectionLostError ||
        failure instanceof ServerClosedConnectionError
    );
}

async function sectionOf(label: string, load: () => Promise<readonly ActivityNode[]>): Promise<SectionNode> {
    try {
        const nodes = await load();
        return { type: "section", label: `${label} (${nodes.length})`, nodes };
    } catch (failure) {
        if (endsEverySection(failure)) {
            throw failure;
        }
        return { type: "section", label, nodes: [{ type: "message", text: (failure as Error).message }] };
    }
}

export class ActivityView implements vscode.TreeDataProvider<ActivityNode>, vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #output: Output;
    readonly #changed = new vscode.EventEmitter<ActivityNode | undefined>();
    readonly onDidChangeTreeData = this.#changed.event;
    #target: { connection: string; project: string } | undefined;
    #subscription: Subscription | undefined;
    #rows: readonly RunRow[] = [];
    #status = "Pick a project in Servers and choose “Show Project Activity”.";
    #retry: NodeJS.Timeout | undefined;
    #resubscribed = false;

    constructor(connections: ConnectionStore, output: Output) {
        this.#connections = connections;
        this.#output = output;
    }

    async watch(connection: string, project: string): Promise<void> {
        await this.#stop();
        this.#target = { connection, project };
        this.#resubscribed = false;
        await this.#subscribe();
    }

    refresh(): void {
        this.#changed.fire(undefined);
    }

    getTreeItem(node: ActivityNode): vscode.TreeItem {
        switch (node.type) {
            case "run": {
                const item = new vscode.TreeItem(runLabel(node.row));
                item.description = runDescription(node.row);
                item.iconPath = new vscode.ThemeIcon(runFailed(node.row) ? "error" : "pass");
                item.tooltip = runDetails(node.row);
                item.command = { command: "mpp.showRun", title: "Show run", arguments: [node.row] };
                return item;
            }
            case "section":
                return new vscode.TreeItem(node.label, vscode.TreeItemCollapsibleState.Expanded);
            case "running":
                return Object.assign(new vscode.TreeItem(`${node.run.kind} ${node.run.name ?? ""}`), {
                    description: `${node.run.username ?? ""} · ${Math.round(node.run.ageMs / 1000)} s`,
                    contextValue: "runningScript",
                    iconPath: new vscode.ThemeIcon("loading~spin"),
                });
            case "deadLettered":
                return Object.assign(
                    new vscode.TreeItem(`${node.run.triggerName ?? ""} on ${node.run.collection ?? ""}`),
                    {
                        description: node.run.lastError,
                        contextValue: "deadLetteredTriggerRun",
                        iconPath: new vscode.ThemeIcon("warning"),
                    },
                );
            case "transaction":
                return transactionItem(node.transaction);
            case "message":
                return new vscode.TreeItem(node.text);
        }
    }

    async getChildren(node?: ActivityNode): Promise<ActivityNode[]> {
        if (node?.type === "section") {
            return [...node.nodes];
        }
        if (node !== undefined) {
            return [];
        }
        const target = this.#target;
        if (target === undefined) {
            return [{ type: "message", text: this.#status }];
        }
        const runs: ActivityNode[] = this.#rows.map((row) => ({ type: "run", row }));
        const recent: ActivityNode = {
            type: "section",
            label: `Recent runs of ${target.project}`,
            nodes: runs.length > 0 ? runs : [{ type: "message", text: this.#status }],
        };
        return [recent, ...(await this.#adminSections(target.connection, target.project))];
    }

    async cancel(node: Extract<ActivityNode, { type: "running" }>): Promise<void> {
        const cancelled = await this.#admin((client) => client.admin().scriptRuns().cancel(node.run.runId));
        this.refresh();
        if (cancelled === false) {
            const name = `${node.run.kind} ${node.run.name ?? ""}`.trim();
            void vscode.window.showInformationMessage(
                `${name} was not cancelled: it already ended, or the server node running it can't be reached.`,
            );
        }
    }

    async resolve(node: DeadLetteredNode, replay: boolean): Promise<void> {
        const decision = replay ? TriggerRunDecision.REPLAY : TriggerRunDecision.DISCARD;
        const resolved = await this.#admin((client) =>
            client.admin().triggerRuns().resolve(node.run.triggerRunId, decision),
        );
        this.refresh();
        if (resolved === false) {
            void vscode.window.showWarningMessage(
                `The run of ${node.run.triggerName ?? "the trigger"} was not ${replay ? "replayed" : "discarded"}: ` +
                    "it was already resolved, or the server node that holds it can't be reached.",
            );
        }
    }

    async resolveTransaction(node: Extract<ActivityNode, { type: "transaction" }>, commit: boolean): Promise<void> {
        const verb = commit ? "Commit" : "Abort";
        const confirmed = await vscode.window.showWarningMessage(
            `${verb} the distributed transaction ${node.transaction.transactionId}?`,
            {
                modal: true,
                detail: `Every participant (${node.transaction.participants.join(", ")}) is told to ${verb.toLowerCase()} it.`,
            },
            verb,
        );
        if (confirmed !== verb) {
            return;
        }
        const decision = commit ? TransactionDecision.COMMIT : TransactionDecision.ABORT;
        await this.#admin((client) => client.admin().transactions().resolve(node.transaction.transactionId, decision));
        this.refresh();
    }

    async showRun(row: RunRow): Promise<void> {
        await this.#output.openReadOnly(`${row.name}-${row.runId}.log`, runDetails(row), "log");
    }

    dispose(): void {
        void this.#stop();
        this.#changed.dispose();
    }

    async #admin<V>(action: (client: MppClient) => Promise<V>): Promise<V | undefined> {
        return this.#target === undefined ? undefined : this.#connections.use(this.#target.connection, action);
    }

    async #adminSections(connection: string, project: string): Promise<ActivityNode[]> {
        try {
            return await this.#connections.use(connection, async (client) => {
                const admin = client.admin();
                const transactions = await sectionOf("In-doubt transactions", async () =>
                    (await admin.transactions().list()).map((transaction) => ({ type: "transaction", transaction })),
                );
                const running = await sectionOf("Running scripts", async () =>
                    (await admin.scriptRuns().list())
                        .filter((run) => run.project === project)
                        .map((run) => ({ type: "running", run })),
                );
                const deadLettered = await sectionOf("Dead-lettered trigger runs", async () =>
                    (await admin.triggerRuns().list(TriggerRunStatus.DEAD_LETTERED))
                        .filter((run) => run.project === project)
                        .map((run) => ({ type: "deadLettered", run })),
                );
                return [...(transactions.nodes.length === 0 ? [] : [transactions]), running, deadLettered];
            });
        } catch (failure) {
            if (failure instanceof ForbiddenError) {
                return [];
            }
            return [{ type: "message", text: (failure as Error).message }];
        }
    }

    async #subscribe(): Promise<void> {
        const target = this.#target;
        if (target === undefined) {
            return;
        }
        try {
            this.#subscription = await this.#connections.use(target.connection, (client) => {
                const runs = client.project(target.project).collection(SCRIPT_RUNS_COLLECTION);
                return runs.listen(runs.query().sort(RUN_STARTED_FIELD, Order.DESC).limit(ACTIVITY_LIMIT), {
                    onUpdate: (update) => {
                        this.#rows = update.results.map(runRowOf);
                        this.#status = "No runs yet.";
                        this.refresh();
                    },
                    onEnded: (reason) => this.#ended(reason),
                    onError: (failure) => {
                        this.#lost(failure);
                    },
                });
            });
        } catch (failure) {
            this.#rows = [];
            if (failure instanceof NotFoundError) {
                this.#status = "No runs yet.";
                this.#retry = setTimeout(() => void this.#subscribe(), RETRY_MS);
            } else if (failure instanceof ConnectionLostError || failure instanceof ServerClosedConnectionError) {
                this.#status = `Reconnecting: ${failure.message}`;
                this.#retry = setTimeout(() => void this.#subscribe(), RETRY_MS);
            } else {
                this.#status = (failure as Error).message;
            }
            this.refresh();
        }
    }

    #lost(failure: unknown): void {
        const message = failure instanceof Error ? failure.message : String(failure);
        this.#output.channel.warn(`Activity: ${message}, reconnecting`);
        this.#subscription = undefined;
        this.#rows = [];
        this.#status = `Reconnecting: ${message}`;
        clearTimeout(this.#retry);
        this.#retry = setTimeout(() => void this.#subscribe(), RETRY_MS);
        this.refresh();
    }

    async #ended(reason: ListenEndedError): Promise<void> {
        this.#subscription = undefined;
        if (!this.#resubscribed) {
            this.#resubscribed = true;
            await this.#subscribe();
            return;
        }
        this.#status = reason.message;
        this.refresh();
    }

    async #stop(): Promise<void> {
        clearTimeout(this.#retry);
        const subscription = this.#subscription;
        this.#subscription = undefined;
        this.#rows = [];
        await subscription?.close().catch(() => undefined);
    }
}
