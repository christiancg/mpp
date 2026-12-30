import {
    ForbiddenError,
    isServiceResource,
    NotFoundError,
    type Document,
    type ResourceDefinition,
    type ResourceInfo,
    type Resources,
    type SecretResourceDefinition,
    type ServiceOptions,
    type ServiceResourceDefinition,
} from "mpp-client";
import { bytesOf, CodecError, decodeResource, encodeResource, ResourceFileKind, textOf } from "./codecs.js";
import { contentVersion, RemoteChangedError } from "./gateway.js";
import { companionOf, ItemKind, pathOf, type MirrorItem } from "./layout.js";
import type { RemoteEntry } from "./plans.js";
import { sha256, type BaseEntry, type Version } from "./state.js";

export const VALUE_HIDDEN = "Value hidden: reading a resource's value or source needs script MANAGE on this project";
export const VALUE_HIDDEN_CODE = "403-6";
export const NEW_SECRET_REFUSAL =
    "a secret is created with MPP: Set Secret Value... in the MPP view, never from the mirror";

const RESOURCE_NAME = /^[A-Za-z0-9_-]{3,64}$/;

export function isResourceName(name: string): boolean {
    return RESOURCE_NAME.test(name);
}

function filesOf(resource: ResourceInfo): [MirrorItem, Uint8Array][] {
    const definition: [MirrorItem, Uint8Array] = [
        { kind: ItemKind.RESOURCE, name: resource.name },
        bytesOf(encodeResource(resource.raw)),
    ];
    if (!isServiceResource(resource) || resource.source === undefined) {
        return [definition];
    }
    return [definition, [{ kind: ItemKind.SERVICE_SOURCE, name: resource.name }, bytesOf(resource.source)]];
}

function contentOf(item: MirrorItem, resource: ResourceInfo | undefined): Uint8Array | undefined {
    if (resource === undefined) {
        return undefined;
    }
    return filesOf(resource).find(([candidate]) => candidate.kind === item.kind)?.[1];
}

function versionOf(content: Uint8Array | undefined): Version | undefined {
    return content === undefined ? undefined : contentVersion(content);
}

function notASource(path: string, name: string, kind: string): CodecError {
    return new CodecError(path, `${name} is a ${kind.toLowerCase()}, and only a service has a .js source`);
}

function common(resource: ResourceInfo): { description?: string; enabled: boolean } {
    return resource.description === undefined
        ? { enabled: resource.enabled }
        : { description: resource.description, enabled: resource.enabled };
}

function serviceOf(decoded: Record<string, unknown>, name: string, source: string): ServiceResourceDefinition {
    return {
        name,
        kind: ResourceFileKind.SERVICE,
        source,
        ...(typeof decoded.description === "string" ? { description: decoded.description } : {}),
        ...(typeof decoded.enabled === "boolean" ? { enabled: decoded.enabled } : {}),
        ...(decoded.options === undefined ? {} : { options: decoded.options as ServiceOptions }),
    };
}

export function secretSave(name: string, value: string, current: Document | undefined): SecretResourceDefinition {
    const description = current?.description;
    return {
        name,
        kind: ResourceFileKind.SECRET,
        value,
        ifVersion: typeof current?.version === "number" ? current.version : 0,
        ...(typeof description === "string" ? { description } : {}),
        ...(typeof current?.enabled === "boolean" ? { enabled: current.enabled } : {}),
    };
}

function instanceOf(info: Document): Document | undefined {
    const instance = info.instance;
    return typeof instance === "object" && instance !== null && !Array.isArray(instance)
        ? (instance as Document)
        : undefined;
}

function labelOf(value: Document[string] | undefined): string {
    return typeof value === "string" ? value : JSON.stringify(value ?? null);
}

export function resourceState(info: Document): string | undefined {
    if (info.enabled === false) {
        return "disabled";
    }
    const instance = instanceOf(info);
    if (info.kind !== ResourceFileKind.SERVICE || instance === undefined) {
        return undefined;
    }
    const pending = typeof instance.pendingCalls === "number" ? instance.pendingCalls : 0;
    const state = labelOf(instance.state);
    return pending > 0 ? `${state} · ${String(pending)} pending` : state;
}

function serviceLines(info: Document): string[] {
    const instance = instanceOf(info);
    const exports = Array.isArray(info.exports) ? info.exports.map(String) : [];
    return [
        ...(instance === undefined ? [] : [`- **instance on this node**: ${labelOf(instance.state)}`]),
        ...(typeof instance?.startedAt === "number"
            ? [`- **started**: ${new Date(instance.startedAt).toISOString()}`]
            : []),
        ...(typeof instance?.lastError === "string" ? [`- **last error**: ${instance.lastError}`] : []),
        `- **exports**: ${exports.length === 0 ? "none" : exports.join(", ")}`,
        ...(typeof info.definer === "string" ? [`- **runs as**: ${info.definer}`] : []),
    ];
}

export function resourceSummary(info: Document): string[] {
    return [
        ...(typeof info.description === "string" ? [info.description] : []),
        `- **kind**: ${labelOf(info.kind)}`,
        `- **version**: ${JSON.stringify(info.version ?? null)}`,
        ...(typeof info.updatedBy === "string" ? [`- **updatedBy**: ${info.updatedBy}`] : []),
        ...(info.kind === ResourceFileKind.SECRET
            ? [`- **value**: ${info.hasValue === true ? "set, never shown" : "not set"}`]
            : []),
        ...(info.kind === ResourceFileKind.SERVICE ? serviceLines(info) : []),
        ...(typeof info.disabledReason === "string" ? [`- **disabled**: ${info.disabledReason}`] : []),
        ...(info.enabled === false && typeof info.disabledReason !== "string"
            ? ["- **disabled**: scripts cannot read it"]
            : []),
    ];
}

export class ResourceMirror {
    readonly #resources: Resources;

    constructor(resources: Resources) {
        this.#resources = resources;
    }

    async list(entries: Map<string, RemoteEntry>, names?: readonly string[]): Promise<void> {
        for (const resource of await this.#listed(true, names)) {
            for (const [item, content] of filesOf(resource)) {
                entries.set(pathOf(item), {
                    version: contentVersion(content),
                    hash: sha256(content),
                    content,
                    info: resource.raw,
                });
            }
        }
    }

    async entry(item: MirrorItem): Promise<RemoteEntry | undefined> {
        const entries = new Map<string, RemoteEntry>();
        await this.list(entries, [item.name]);
        return entries.get(pathOf(item));
    }

    async read(item: MirrorItem): Promise<Uint8Array | undefined> {
        try {
            return (await this.entry(item))?.content;
        } catch (failure) {
            if (!(failure instanceof ForbiddenError && failure.rawCode === VALUE_HIDDEN_CODE)) {
                throw failure;
            }
        }
        const [resource] = await this.#listed(false, [item.name]);
        if (resource === undefined) {
            return undefined;
        }
        const hidden = item.kind === ItemKind.RESOURCE ? ResourceFileKind.CONFIG : ResourceFileKind.SERVICE;
        if (resource.kind === hidden) {
            return bytesOf(VALUE_HIDDEN);
        }
        return item.kind === ItemKind.RESOURCE ? bytesOf(encodeResource(resource.raw)) : undefined;
    }

    async write(
        item: MirrorItem,
        content: Uint8Array,
        base: BaseEntry | undefined,
        companion: Uint8Array | undefined,
    ): Promise<Version> {
        const path = pathOf(item);
        const current = await this.#current(item.name);
        const currentContent = contentOf(item, current);
        if (currentContent !== undefined && sha256(currentContent) === sha256(content)) {
            return contentVersion(currentContent);
        }
        if (versionOf(currentContent) !== base?.version) {
            throw new RemoteChangedError(path);
        }
        const definition =
            item.kind === ItemKind.SERVICE_SOURCE
                ? this.#withSource(item, textOf(path, content), current, companion)
                : this.#withDefinition(item, textOf(path, content), current, companion);
        await this.#resources.save({ ...definition, ifVersion: current?.version ?? 0 });
        return versionOf(contentOf(item, await this.#current(item.name))) ?? "";
    }

    async remove(item: MirrorItem): Promise<void> {
        if (item.kind === ItemKind.RESOURCE) {
            await this.#resources.delete(item.name);
            return;
        }
        const [current] = await this.#listed(false, [item.name]);
        if (current !== undefined && isServiceResource(current)) {
            throw new CodecError(
                pathOf(item),
                `a service needs its source: delete ${pathOf({ kind: ItemKind.RESOURCE, name: item.name })} to delete the service`,
            );
        }
    }

    async #listed(includeValues: boolean, names: readonly string[] | undefined): Promise<ResourceInfo[]> {
        try {
            return await this.#resources.list(names === undefined ? { includeValues } : { includeValues, names });
        } catch (failure) {
            if (failure instanceof NotFoundError && names !== undefined) {
                return [];
            }
            throw failure;
        }
    }

    async #current(name: string): Promise<ResourceInfo | undefined> {
        return (await this.#listed(true, [name])).find((resource) => resource.name === name);
    }

    #withDefinition(
        item: MirrorItem,
        text: string,
        current: ResourceInfo | undefined,
        companion: Uint8Array | undefined,
    ): ResourceDefinition {
        const path = pathOf(item);
        const decoded = decodeResource(item, text);
        switch (decoded.kind) {
            case ResourceFileKind.CONFIG:
                return decoded as unknown as ResourceDefinition;
            case ResourceFileKind.SECRET:
                if (current === undefined) {
                    throw new CodecError(path, NEW_SECRET_REFUSAL);
                }
                return decoded as unknown as ResourceDefinition;
            case ResourceFileKind.SERVICE: {
                const sourceItem = companionOf(item) ?? item;
                const source =
                    current !== undefined && isServiceResource(current)
                        ? current.source
                        : companion === undefined
                          ? undefined
                          : textOf(pathOf(sourceItem), companion);
                if (source === undefined) {
                    throw new CodecError(path, `a service needs its source in ${pathOf(sourceItem)}`);
                }
                return serviceOf(decoded, item.name, source);
            }
        }
    }

    #withSource(
        item: MirrorItem,
        source: string,
        current: ResourceInfo | undefined,
        companion: Uint8Array | undefined,
    ): ResourceDefinition {
        const path = pathOf(item);
        if (current !== undefined) {
            if (!isServiceResource(current)) {
                throw notASource(path, item.name, current.kind);
            }
            return {
                name: item.name,
                kind: ResourceFileKind.SERVICE,
                source,
                options: current.options,
                ...common(current),
            };
        }
        const definitionItem = companionOf(item) ?? item;
        if (companion === undefined) {
            throw new CodecError(path, `create ${pathOf(definitionItem)} with "kind": "SERVICE" first`);
        }
        const decoded = decodeResource(definitionItem, textOf(pathOf(definitionItem), companion));
        if (decoded.kind !== ResourceFileKind.SERVICE) {
            throw notASource(path, item.name, decoded.kind);
        }
        return serviceOf(decoded, item.name, source);
    }
}
