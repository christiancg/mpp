import type { ResourceDefinition, ResourceListOptions, ServiceOptions } from "../resources/types.js";
import { request, type RequestEncoder } from "./request-encoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function optional(field: string, value: Json | undefined): JsonObject {
    return value === undefined ? {} : { [field]: value };
}

function serviceOptions(options: ServiceOptions): JsonObject {
    return {
        ...optional("idleTimeoutMs", options.idleTimeoutMs),
        ...optional("callTimeoutMs", options.callTimeoutMs),
        ...optional("maxPendingCalls", options.maxPendingCalls),
    };
}

function body(encoder: RequestEncoder, definition: ResourceDefinition): JsonObject {
    switch (definition.kind) {
        case "config":
            return { value: encoder.value(definition.value, "value") };
        case "secret":
            return definition.value === undefined ? {} : { value: encoder.value(definition.value, "value") };
        case "service":
            return {
                source: definition.source,
                ...(definition.options === undefined ? {} : { options: serviceOptions(definition.options) }),
            };
    }
}

export function saveResource(encoder: RequestEncoder, project: string, definition: ResourceDefinition): JsonObject {
    return {
        ...request("SAVE_RESOURCE", project),
        name: definition.name,
        kind: definition.kind,
        ...optional("description", definition.description),
        ...body(encoder, definition),
        ...optional("enabled", definition.enabled),
        ...optional("ifVersion", definition.ifVersion),
    };
}

export function deleteResource(project: string, name: string): JsonObject {
    return { ...request("DELETE_RESOURCE", project), name };
}

export function listResources(project: string, options: ResourceListOptions): JsonObject {
    return {
        ...request("LIST_RESOURCES", project),
        ...optional("names", options.names === undefined ? undefined : [...options.names]),
        ...optional("includeValues", options.includeValues),
    };
}
