import type { ClientContext } from "../internal/client-context.js";
import { sharedModule } from "../internal/descriptors.js";
import { documents, numberOf } from "../internal/response-decoder.js";
import { deleteSharedModule, listSharedModules, saveSharedModule } from "../internal/shared-module-request-encoder.js";
import type { SharedModuleDefinition, SharedModuleInfo, SharedModuleListOptions, SharedModuleSaved } from "./types.js";

export class SharedModules {
    readonly #context: ClientContext;

    constructor(context: ClientContext) {
        this.#context = context;
    }

    async save(definition: SharedModuleDefinition): Promise<SharedModuleSaved> {
        const reply = await this.#context.channel.send("SAVE_SHARED_MODULE", saveSharedModule(definition));
        return { version: numberOf(reply.version) ?? 0 };
    }

    async delete(name: string): Promise<void> {
        await this.#context.channel.send("DELETE_SHARED_MODULE", deleteSharedModule(name));
    }

    async list(options: SharedModuleListOptions = {}): Promise<SharedModuleInfo[]> {
        const reply = await this.#context.channel.send("LIST_SHARED_MODULES", listSharedModules(options));
        return documents(reply, "sharedModules").map(sharedModule);
    }
}
