import type { Document } from "mpp-client";

const KILOBYTE = 1024;
const UNITS = ["B", "KiB", "MiB", "GiB", "TiB"] as const;

type Fields = Readonly<Record<string, unknown>>;

function isRecord(value: unknown): value is Fields {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function records(value: unknown): Fields[] {
    return Array.isArray(value) ? (value as unknown[]).filter(isRecord) : [];
}

function numberOf(value: unknown): number {
    return typeof value === "number" ? value : 0;
}

function count(value: unknown): string {
    return numberOf(value).toLocaleString("en-US");
}

function plural(value: unknown, singular: string, many = `${singular}s`): string {
    return `${count(value)} ${numberOf(value) === 1 ? singular : many}`;
}

function names(value: unknown): string[] {
    return Array.isArray(value) ? value.filter((name): name is string => typeof name === "string") : [];
}

export function bytesText(bytes: number): string {
    let size = bytes;
    let unit = 0;
    while (size >= KILOBYTE && unit < UNITS.length - 1) {
        size /= KILOBYTE;
        unit += 1;
    }
    return unit === 0 ? `${size} B` : `${size.toFixed(1)} ${UNITS[unit]}`;
}

function sizeOf(value: unknown): string {
    return bytesText(numberOf(value));
}

function indexesText(collection: Fields): string {
    const unique = names(collection.uniqueIndexes);
    const text = names(collection.textIndexes);
    const plain = names(collection.indexes).filter((name) => !unique.includes(name));
    const parts = [...plain, ...unique.map((name) => `${name} (unique)`), ...text.map((name) => `${name} (text)`)];
    return parts.length === 0 ? "no indexes" : `indexes ${parts.join(", ")}`;
}

function collectionLine(collection: Fields): string {
    return `${String(collection.name)}: ${plural(collection.documentCount, "document")}, ${plural(collection.pageCount, "page")}, ${sizeOf(collection.sizeBytes)}, ${indexesText(collection)}`;
}

function liveLine(live: unknown): string[] {
    if (!isRecord(live)) {
        return [];
    }
    const entrypoints = records(live.entrypoints).map((entry) => `${String(entry.name)} ${count(entry.open)}`);
    const detail = entrypoints.length === 0 ? "" : ` (${entrypoints.join(", ")})`;
    return [`Live streams: ${count(live.open)} open${detail}`];
}

export function projectStatsLines(stats: Document, project: string): string[] | undefined {
    const found = records(stats.projects).find((candidate) => candidate.name === project);
    if (found === undefined) {
        return undefined;
    }
    const files = isRecord(found.files)
        ? [`Files: ${plural(found.files.entryCount, "entry", "entries")}, ${sizeOf(found.files.sizeBytes)}`]
        : [];
    return [
        `${plural(found.collectionCount, "collection")}, ${plural(found.indexCount, "index", "indexes")}, ${plural(found.pageCount, "page")}, ${plural(found.documentCount, "document")}, ${sizeOf(found.sizeBytes)}`,
        ...files,
        ...liveLine(found.liveStreams),
        ...records(found.collections).map(collectionLine),
    ];
}

function memoryLine(memory: Fields): string {
    const heap = `heap ${sizeOf(memory.heapUsedBytes)} of ${sizeOf(memory.heapMaxBytes)}`;
    if (memory.cachingDisabled === true) {
        return `Memory: ${heap}, cache off`;
    }
    const limit = memory.cacheUnlimited === true ? "unlimited" : sizeOf(memory.cacheMaxBytes);
    return `Memory: ${heap}, cache ${sizeOf(memory.userCacheBytes)} of ${limit}`;
}

function totalsLine(totals: Fields): string {
    const users = totals.userCount === undefined ? [] : [plural(totals.userCount, "user")];
    return `Totals: ${[
        ...users,
        plural(totals.projectCount, "project"),
        plural(totals.collectionCount, "collection"),
        plural(totals.indexCount, "index", "indexes"),
        plural(totals.documentCount, "document"),
        sizeOf(totals.sizeBytes),
    ].join(", ")}`;
}

function section(stats: Document, key: string, render: (fields: Fields) => string): string[] {
    const fields = stats[key];
    return isRecord(fields) ? [render(fields)] : [];
}

export function nodeStatsLines(stats: Document): string[] {
    return [
        ...section(stats, "totals", totalsLine),
        ...section(stats, "memory", memoryLine),
        ...section(stats, "triggers", (t) =>
            t.enabled === false
                ? "Triggers: off"
                : `Triggers: ${count(t.fired)} fired, ${count(t.failed)} failed, ${count(t.dropped)} dropped, ${count(t.queued)} queued`,
        ),
        ...section(stats, "schedules", (s) =>
            s.enabled === false
                ? "Schedules: off"
                : `Schedules: ${count(s.registered)} registered, ${count(s.fired)} fired, ${count(s.failed)} failed, ${count(s.skipped)} skipped`,
        ),
        ...section(
            stats,
            "scripts",
            (s) =>
                `Scripts: ${count(s.running)} of ${count(s.capacity)} running, ${count(s.refused)} refused, ${count(s.waited)} waited`,
        ),
        ...section(
            stats,
            "liveStreams",
            (l) => `Live streams: ${count(l.open)} of ${count(l.capacity)} open, ${count(l.refused)} refused`,
        ),
        ...section(
            stats,
            "background",
            (b) =>
                `Background: ${count(b.indexQueued)} index updates, ${count(b.maintenanceQueued)} maintenance tasks waiting`,
        ),
        ...section(stats, "inDoubtTransactions", (t) => `In-doubt transactions: ${count(t.count)}`),
    ];
}
