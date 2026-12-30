import type { Document } from "../document.js";
import type { ClientContext } from "../internal/client-context.js";
import { trigger } from "../internal/descriptors.js";
import {
    booleanOf,
    document as documentOf,
    documents,
    numberOf,
    strings,
    textOf,
} from "../internal/response-decoder.js";
import type { TriggerDefinition, TriggerEvent, TriggerInfo, TriggerSaved, TriggerTestResult } from "./definitions.js";

export class Triggers {
    readonly #context: ClientContext;
    readonly #project: string;
    readonly #collection: string;

    constructor(context: ClientContext, project: string, collection: string) {
        this.#context = context;
        this.#project = project;
        this.#collection = collection;
    }

    async save(definition: TriggerDefinition): Promise<TriggerSaved> {
        const reply = await this.#context.channel.send(
            "SAVE_TRIGGER",
            this.#context.scripts.saveTrigger(this.#project, this.#collection, definition),
        );
        return { version: numberOf(reply.version) ?? 0, definer: textOf(reply.definer) ?? "" };
    }

    async delete(name: string): Promise<void> {
        await this.#context.channel.send(
            "DELETE_TRIGGER",
            this.#context.scripts.deleteTrigger(this.#project, this.#collection, name),
        );
    }

    async list(): Promise<TriggerInfo[]> {
        const reply = await this.#context.channel.send(
            "LIST_TRIGGERS",
            this.#context.scripts.listTriggers(this.#project, this.#collection),
        );
        return documents(reply, "triggers").map(trigger);
    }

    async test(name: string, event: TriggerEvent, document: Document): Promise<TriggerTestResult> {
        const reply = await this.#context.channel.send(
            "TEST_TRIGGER",
            this.#context.scripts.testTrigger(this.#project, this.#collection, name, event, document),
        );
        return {
            decision: textOf(reply.decision) ?? "",
            document: documentOf(reply, "document"),
            logs: strings(reply.logs),
            logsTruncated: booleanOf(reply.logsTruncated, false),
            reason: textOf(reply.reason),
            stack: strings(reply.stack),
        };
    }
}
