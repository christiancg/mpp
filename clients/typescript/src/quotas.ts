export type ProjectQuota =
    | "collections"
    | "procedures"
    | "schedules"
    | "entrypoints"
    | "middlewares"
    | "staticMounts"
    | "resources"
    | "concurrentScripts"
    | "liveStreams"
    | "dataBytes"
    | "fileBytes"
    | "fileEntries"
    | "services"
    | "serviceMemoryBytes"
    | "serviceInstructionsPerSecond";

export type ProjectQuotas = Readonly<Partial<Record<ProjectQuota, number>>>;

export type ProjectQuotaChanges = Readonly<Partial<Record<ProjectQuota, number | null>>>;

export interface QuotaLimit {
    readonly limit: number;
    readonly unlimited: boolean;
    readonly overridden: boolean;
}

export type EffectiveProjectQuotas = Readonly<Partial<Record<ProjectQuota, QuotaLimit>>>;
