const UNLISTED: Readonly<Record<string, string>> = {
    "mpp.loadMore": "Load More",
    "mpp.showRun": "Show Run",
    "mpp.showHiddenSource": "Show Hidden Source",
};

function isContribution(value: unknown): value is { readonly command: string; readonly title: string } {
    const entry = value as { command?: unknown; title?: unknown } | null;
    return typeof entry?.command === "string" && typeof entry.title === "string";
}

export function commandTitles(manifest: unknown): ReadonlyMap<string, string> {
    const contributed = (manifest as { contributes?: { commands?: unknown } }).contributes?.commands;
    const titles = new Map(Object.entries(UNLISTED));
    for (const entry of Array.isArray(contributed) ? contributed.filter(isContribution) : []) {
        titles.set(entry.command, entry.title.replace(/\.{3}$/, ""));
    }
    return titles;
}
