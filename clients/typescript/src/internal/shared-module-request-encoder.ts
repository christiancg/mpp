import type { SharedModuleDefinition, SharedModuleListOptions } from "../shared/types.js";
import { projectName } from "./names.js";
import { request } from "./request-encoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function optional(field: string, value: Json | undefined): JsonObject {
    return value === undefined ? {} : { [field]: value };
}

function audience(definition: SharedModuleDefinition): JsonObject {
    const everyProject = definition.allProjects === true;
    const projects = definition.projects;
    if (everyProject === (projects !== undefined && projects.length > 0)) {
        throw new TypeError("a shared module takes exactly one of allProjects: true and a non-empty projects");
    }
    return everyProject ? { allProjects: true } : { projects: [...(projects ?? [])] };
}

export function saveSharedModule(definition: SharedModuleDefinition): JsonObject {
    return {
        ...request("SAVE_SHARED_MODULE"),
        name: definition.name,
        script: definition.source,
        ...optional("description", definition.description),
        ...audience(definition),
        ...optional("enabled", definition.enabled),
        ...optional("ifVersion", definition.ifVersion),
    };
}

export function deleteSharedModule(name: string): JsonObject {
    return { ...request("DELETE_SHARED_MODULE"), name };
}

export function listSharedModules(options: SharedModuleListOptions): JsonObject {
    const project = options.project === undefined ? undefined : projectName(options.project);
    return { ...request("LIST_SHARED_MODULES", project), ...optional("includeSource", options.includeSource) };
}
