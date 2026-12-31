import type { ClientContext } from "../internal/client-context.js";
import { emptyOn } from "../internal/collection-ops.js";
import { scriptRun, transaction, triggerRun, user } from "../internal/descriptors.js";
import { booleanOf, documents, numberOf } from "../internal/response-decoder.js";
import { ErrorCode } from "../errors/error-codes.js";
import type { Filter } from "../query/types.js";
import type {
    Permissions,
    ScriptRun,
    TransactionDecision,
    TransactionInfo,
    TriggerRun,
    TriggerRunDecision,
    TriggerRunStatus,
    UserInfo,
} from "./types.js";

export class Users {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    async create(username: string, password: string, permissions?: Permissions): Promise<void> {
        await this.#context.channel.send(
            "CREATE_USER",
            this.#context.scripts.createUser(username, password, permissions),
        );
    }

    async delete(username: string): Promise<void> {
        await this.#context.channel.send("DELETE_USER", this.#context.scripts.deleteUser(username));
    }

    async changePermissions(username: string, permissions: Permissions): Promise<void> {
        await this.#context.channel.send(
            "CHANGE_PERMISSIONS",
            this.#context.scripts.changePermissions(username, permissions),
        );
    }

    async setPassword(username: string, newPassword: string): Promise<void> {
        await this.#context.channel.send(
            "SET_PASSWORD",
            this.#context.scripts.setPassword(username, undefined, newPassword),
        );
    }

    async list(filter?: Filter): Promise<UserInfo[]> {
        const request = this.#context.scripts.listUsers(filter === undefined ? [] : [{ type: "FILTER", filter }]);
        const read = async (): Promise<UserInfo[]> =>
            documents(await this.#context.channel.send("LIST_USERS", request), "users").map(user);
        return emptyOn(ErrorCode.NO_USERS_FOUND, [], () => emptyOn(ErrorCode.NO_RESULTS, [], read));
    }
}

export class DistributedTransactions {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    async list(): Promise<TransactionInfo[]> {
        const reply = await this.#context.channel.send("LIST_TRANSACTIONS", this.#context.scripts.listTransactions());
        return documents(reply, "transactions").map(transaction);
    }

    async resolve(transactionId: string, decision: TransactionDecision): Promise<void> {
        await this.#context.channel.send(
            "RESOLVE_TRANSACTION",
            this.#context.scripts.resolveTransaction(transactionId, decision),
        );
    }
}

export class ScriptRuns {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    async list(): Promise<ScriptRun[]> {
        const reply = await this.#context.channel.send("LIST_SCRIPT_RUNS", this.#context.scripts.listScriptRuns());
        return documents(reply, "runs").map(scriptRun);
    }

    async cancel(runId: string): Promise<boolean> {
        const reply = await this.#context.channel.send(
            "CANCEL_SCRIPT_RUN",
            this.#context.scripts.cancelScriptRun(runId),
        );
        return booleanOf(reply.cancelled, false);
    }

    async closeLiveStreams(): Promise<number> {
        const reply = await this.#context.channel.send(
            "CLOSE_LIVE_STREAMS",
            this.#context.scripts.closeLiveStreams(undefined, undefined),
        );
        return numberOf(reply.closedCount) ?? 0;
    }
}

export class TriggerRuns {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    async list(status?: TriggerRunStatus): Promise<TriggerRun[]> {
        const reply = await this.#context.channel.send(
            "LIST_TRIGGER_RUNS",
            this.#context.scripts.listTriggerRuns(status),
        );
        return documents(reply, "runs").map(triggerRun);
    }

    async resolve(triggerRunId: string, decision: TriggerRunDecision): Promise<boolean> {
        const reply = await this.#context.channel.send(
            "RESOLVE_TRIGGER_RUN",
            this.#context.scripts.resolveTriggerRun(triggerRunId, decision),
        );
        return booleanOf(reply.resolved, false);
    }
}

export class Admin {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    users(): Users {
        return new Users(this.#context);
    }

    transactions(): DistributedTransactions {
        return new DistributedTransactions(this.#context);
    }

    scriptRuns(): ScriptRuns {
        return new ScriptRuns(this.#context);
    }

    triggerRuns(): TriggerRuns {
        return new TriggerRuns(this.#context);
    }
}
