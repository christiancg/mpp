import type { Document } from "../document.js";

export interface SharedModuleFields {
    readonly name: string;
    readonly source: string;
    readonly description?: string;
    readonly enabled?: boolean;
    readonly ifVersion?: number;
}

export type SharedModuleDefinition = SharedModuleFields &
    (
        | { readonly allProjects: true; readonly projects?: never }
        | { readonly projects: readonly string[]; readonly allProjects?: false }
    );

export interface SharedModuleListOptions {
    readonly project?: string;
    readonly includeSource?: boolean;
}

export interface SharedModuleSaved {
    readonly version: number;
}

export interface SharedModuleInfo {
    readonly name: string;
    readonly description: string | undefined;
    readonly allProjects: boolean;
    readonly projects: readonly string[];
    readonly version: number;
    readonly enabled: boolean;
    readonly sourceHash: string | undefined;
    readonly source: string | undefined;
    readonly createdAt: number;
    readonly updatedAt: number;
    readonly updatedBy: string | undefined;
    readonly raw: Document;
}
