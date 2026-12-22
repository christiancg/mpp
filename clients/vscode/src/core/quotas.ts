import type { Document } from "mpp-client";

export const QUOTA_NAMES = [
    "collections",
    "procedures",
    "schedules",
    "entrypoints",
    "middlewares",
    "staticMounts",
    "resources",
    "concurrentScripts",
    "liveStreams",
    "dataBytes",
    "fileBytes",
    "fileEntries",
    "services",
    "serviceMemoryBytes",
    "serviceInstructionsPerSecond",
] as const;

export type QuotaName = (typeof QUOTA_NAMES)[number];

export interface QuotaRow {
    readonly name: QuotaName;
    readonly limit: number;
    readonly unlimited: boolean;
    readonly overridden: boolean;
    readonly used: number | undefined;
}

export type QuotaInput = { readonly value: number } | { readonly problem: string };

const BYTE_QUOTAS: ReadonlySet<QuotaName> = new Set(["dataBytes", "fileBytes", "serviceMemoryBytes"]);
const ZERO_IS_UNLIMITED: ReadonlySet<QuotaName> = new Set([
    "concurrentScripts",
    "liveStreams",
    "dataBytes",
    "fileBytes",
]);
const BYTE_UNITS = ["B", "KiB", "MiB", "GiB", "TiB"] as const;
const UNIT_POWERS: Readonly<Record<string, number>> = { "": 0, b: 0, k: 1, m: 2, g: 3, t: 4 };
const AMOUNT = /^(\d+(?:\.\d+)?)\s*(?:([kmgt]?)(?:i?b)?)?$/i;
const PROJECT_NAME = /^[A-Za-z0-9_-]{3,64}$/;
const COUNT_FORMAT = new Intl.NumberFormat("en-US");

function recordOf(value: unknown): Record<string, unknown> | undefined {
    return typeof value === "object" && value !== null && !Array.isArray(value)
        ? (value as Record<string, unknown>)
        : undefined;
}

function numberOf(value: unknown): number | undefined {
    return typeof value === "number" && Number.isFinite(value) ? value : undefined;
}

function rowOf(name: QuotaName, value: unknown): QuotaRow[] {
    const row = recordOf(value);
    const limit = numberOf(row?.limit);
    if (row === undefined || limit === undefined) {
        return [];
    }
    return [
        {
            name,
            limit,
            unlimited: row.unlimited === true,
            overridden: row.overridden === true,
            used: numberOf(row.used),
        },
    ];
}

export function quotasIn(stats: Document, project: string): QuotaRow[] | undefined {
    const projects = Array.isArray(stats.projects) ? stats.projects : [];
    const listed = projects.map(recordOf).find((candidate) => candidate?.name === project);
    const quotas = recordOf(listed?.quotas);
    return quotas === undefined ? undefined : QUOTA_NAMES.flatMap((name) => rowOf(name, quotas[name]));
}

export function isProjectName(name: string): boolean {
    return PROJECT_NAME.test(name);
}

export function zeroIsUnlimited(name: QuotaName): boolean {
    return ZERO_IS_UNLIMITED.has(name);
}

export function formatAmount(name: QuotaName, value: number): string {
    if (!BYTE_QUOTAS.has(name)) {
        return COUNT_FORMAT.format(value);
    }
    let scaled = value;
    let unit = 0;
    while (scaled >= 1024 && unit < BYTE_UNITS.length - 1) {
        scaled /= 1024;
        unit += 1;
    }
    const digits = Number.isInteger(scaled) ? scaled.toString() : scaled.toFixed(1);
    return `${digits} ${BYTE_UNITS[unit] ?? "B"}`;
}

export function quotaDescription(row: QuotaRow): string {
    const limit = row.unlimited ? "unlimited" : formatAmount(row.name, row.limit);
    const amount = row.used === undefined ? limit : `${formatAmount(row.name, row.used)} of ${limit}`;
    return row.overridden ? `${amount}, override` : amount;
}

export function quotaTooltip(row: QuotaRow): string[] {
    const limit = row.unlimited ? "unlimited" : `${formatAmount(row.name, row.limit)} (${String(row.limit)})`;
    return [
        `- **limit**: ${limit}`,
        `- **used**: ${row.used === undefined ? "not readable" : formatAmount(row.name, row.used)}`,
        `- **source**: ${row.overridden ? "this project's override" : "the server default"}`,
    ];
}

export function quotaHint(name: QuotaName): string {
    const unit = BYTE_QUOTAS.has(name) ? "bytes, or with a unit such as 512MiB or 2GiB" : "a whole number";
    return zeroIsUnlimited(name) ? `${unit}; 0 is unlimited` : unit;
}

export function editableAmount(row: QuotaRow): string {
    if (!BYTE_QUOTAS.has(row.name) || row.limit < 1024) {
        return String(row.limit);
    }
    return formatAmount(row.name, row.limit).replace(" ", "");
}

export function parseQuotaValue(name: QuotaName, text: string): QuotaInput {
    const match = AMOUNT.exec(text.trim());
    const unit = (match?.[2] ?? "").toLowerCase();
    if (match === null || (!BYTE_QUOTAS.has(name) && /[a-z]/i.test(text))) {
        return { problem: `enter ${quotaHint(name)}` };
    }
    const value = Number(match[1]) * 1024 ** (UNIT_POWERS[unit] ?? 0);
    if (!Number.isSafeInteger(value)) {
        return { problem: "the amount must come to a whole number of at most 2^53" };
    }
    return { value };
}
