import type { Document, Value } from "../document.js";

export const ResourceKind = { CONFIG: "CONFIG", SECRET: "SECRET", SERVICE: "SERVICE" } as const;
export type ResourceKind = (typeof ResourceKind)[keyof typeof ResourceKind];

export interface ServiceOptions {
    readonly idleTimeoutMs?: number;
    readonly callTimeoutMs?: number;
    readonly maxPendingCalls?: number;
}

export interface ResourceFields {
    readonly name: string;
    readonly description?: string;
    readonly enabled?: boolean;
    readonly ifVersion?: number;
}

export interface ConfigResourceDefinition extends ResourceFields {
    readonly kind: "CONFIG";
    readonly value: Value;
}

export interface SecretResourceDefinition extends ResourceFields {
    readonly kind: "SECRET";
    readonly value?: Value;
}

export interface ServiceResourceDefinition extends ResourceFields {
    readonly kind: "SERVICE";
    readonly source: string;
    readonly options?: ServiceOptions;
}

export type ResourceDefinition = ConfigResourceDefinition | SecretResourceDefinition | ServiceResourceDefinition;

export interface ResourceListOptions {
    readonly names?: readonly string[];
    readonly includeValues?: boolean;
}

export interface ResourceSaved {
    readonly version: number;
}

export interface ResourceInfoFields {
    readonly name: string;
    readonly description: string | undefined;
    readonly enabled: boolean;
    readonly version: number;
    readonly createdAt: number;
    readonly updatedAt: number;
    readonly updatedBy: string | undefined;
    readonly disabledReason: string | undefined;
    readonly raw: Document;
}

export interface ConfigResourceInfo extends ResourceInfoFields {
    readonly kind: "CONFIG";
    readonly value: Value | undefined;
}

export interface SecretResourceInfo extends ResourceInfoFields {
    readonly kind: "SECRET";
    readonly hasValue: boolean;
}

export interface ServiceInstanceInfo {
    readonly state: string;
    readonly startedAt: number | undefined;
    readonly pendingCallCount: number;
    readonly lastError: string | undefined;
}

export interface ServiceResourceInfo extends ResourceInfoFields {
    readonly kind: "SERVICE";
    readonly options: ServiceOptions;
    readonly exports: readonly string[];
    readonly definer: string | undefined;
    readonly source: string | undefined;
    readonly instance: ServiceInstanceInfo | undefined;
}

export interface OtherResourceInfo extends ResourceInfoFields {
    readonly kind: string;
}

export type ResourceInfo = ConfigResourceInfo | SecretResourceInfo | ServiceResourceInfo | OtherResourceInfo;

export function isConfigResource(resource: ResourceInfo): resource is ConfigResourceInfo {
    return resource.kind === ResourceKind.CONFIG;
}

export function isSecretResource(resource: ResourceInfo): resource is SecretResourceInfo {
    return resource.kind === ResourceKind.SECRET;
}

export function isServiceResource(resource: ResourceInfo): resource is ServiceResourceInfo {
    return resource.kind === ResourceKind.SERVICE;
}
