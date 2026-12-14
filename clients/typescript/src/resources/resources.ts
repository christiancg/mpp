import type { ClientContext } from "../internal/client-context.js";
import { resource } from "../internal/descriptors.js";
import { deleteResource, listResources, saveResource } from "../internal/resource-request-encoder.js";
import { documents, numberOf } from "../internal/response-decoder.js";
import type { ResourceDefinition, ResourceInfo, ResourceListOptions, ResourceSaved } from "./types.js";

export class Resources {
    readonly #context: ClientContext;
    readonly #project: string;

    constructor(context: ClientContext, project: string) {
        this.#context = context;
        this.#project = project;
    }

    async save(definition: ResourceDefinition): Promise<ResourceSaved> {
        const reply = await this.#context.channel.send(
            "SAVE_RESOURCE",
            saveResource(this.#context.encoder, this.#project, definition),
        );
        return { version: numberOf(reply.version) ?? 0 };
    }

    async delete(name: string): Promise<void> {
        await this.#context.channel.send("DELETE_RESOURCE", deleteResource(this.#project, name));
    }

    async list(options: ResourceListOptions = {}): Promise<ResourceInfo[]> {
        const reply = await this.#context.channel.send("LIST_RESOURCES", listResources(this.#project, options));
        return documents(reply, "resources").map(resource);
    }
}
