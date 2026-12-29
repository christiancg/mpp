import type { ClientContext } from "../internal/client-context.js";
import { staticMount } from "../internal/descriptors.js";
import { deleteStaticMount, listStaticMounts, saveStaticMount } from "../internal/file-request-encoder.js";
import { documents, numberOf } from "../internal/response-decoder.js";
import type { StaticMountDefinition, StaticMountInfo, StaticMountSaved } from "./types.js";

export class StaticMounts {
    readonly #context: ClientContext;
    readonly #project: string;

    constructor(context: ClientContext, project: string) {
        this.#context = context;
        this.#project = project;
    }

    async save(definition: StaticMountDefinition): Promise<StaticMountSaved> {
        const reply = await this.#context.channel.send("SAVE_STATIC_MOUNT", saveStaticMount(this.#project, definition));
        return { version: numberOf(reply.version) ?? 0 };
    }

    async delete(name: string): Promise<void> {
        await this.#context.channel.send("DELETE_STATIC_MOUNT", deleteStaticMount(this.#project, name));
    }

    async list(): Promise<StaticMountInfo[]> {
        const reply = await this.#context.channel.send("LIST_STATIC_MOUNTS", listStaticMounts(this.#project));
        return documents(reply, "staticMounts").map(staticMount);
    }
}
