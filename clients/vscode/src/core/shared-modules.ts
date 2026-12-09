import type { Document } from "mpp-client";

export const SOURCE_HIDDEN = "Source hidden: reading a shared module needs script MANAGE on this project";
export const SOURCE_HIDDEN_CODE = "403-6";

function projectsOf(info: Document): string {
    if (info.allProjects === true) {
        return "every project";
    }
    const projects = Array.isArray(info.projects) ? info.projects.map(String) : [];
    return projects.length === 0 ? "no project you can see" : projects.join(", ");
}

export function sourceIsReadable(info: Document | undefined): boolean {
    return typeof info?.sourceHash === "string";
}

export function sharedModuleSummary(info: Document): string[] {
    return [
        ...(typeof info.description === "string" ? [info.description] : []),
        `- **version**: ${JSON.stringify(info.version ?? null)}`,
        ...(typeof info.updatedBy === "string" ? [`- **updatedBy**: ${info.updatedBy}`] : []),
        `- **shared with**: ${projectsOf(info)}`,
        ...(info.enabled === false ? ["- **disabled**: scripts cannot import it"] : []),
    ];
}
