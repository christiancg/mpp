export type ProjectQuotaName =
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

export type ProjectQuotas = Readonly<Partial<Record<ProjectQuotaName, number>>>;

export type ProjectQuotaChanges = Readonly<Partial<Record<ProjectQuotaName, number | null>>>;

export interface ProjectQuota {
    readonly limit: number;
    readonly unlimited: boolean;
    readonly overridden: boolean;
}

export type EffectiveProjectQuotas = Readonly<Partial<Record<ProjectQuotaName, ProjectQuota>>>;
