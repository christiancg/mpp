import type { Document } from "mpp-client";

export interface LiveStreams {
    readonly open: number;
    readonly byEntrypoint: ReadonlyMap<string, number>;
}

function recordOf(value: unknown): Record<string, unknown> | undefined {
    return typeof value === "object" && value !== null && !Array.isArray(value)
        ? (value as Record<string, unknown>)
        : undefined;
}

function countOf(value: unknown): number {
    return typeof value === "number" && Number.isFinite(value) ? value : 0;
}

export function liveStreamsIn(stats: Document, project: string): LiveStreams | undefined {
    const projects = Array.isArray(stats.projects) ? stats.projects : [];
    const listed = projects.map(recordOf).find((candidate) => candidate?.name === project);
    const live = recordOf(listed?.liveStreams);
    if (live === undefined) {
        return undefined;
    }
    const byEntrypoint = new Map<string, number>();
    for (const entry of Array.isArray(live.entrypoints) ? live.entrypoints.map(recordOf) : []) {
        if (typeof entry?.name === "string") {
            byEntrypoint.set(entry.name, countOf(entry.open));
        }
    }
    return { open: countOf(live.open), byEntrypoint };
}

export function liveDescription(open: number | undefined): string {
    return open === undefined ? "live" : `live, ${String(open)} open`;
}

export function closedMessage(closed: number): string {
    return `Closed ${String(closed)} live ${closed === 1 ? "stream" : "streams"}.`;
}
