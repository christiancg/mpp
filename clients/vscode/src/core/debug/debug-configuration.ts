import { basename } from "node:path";
import type { Document } from "mpp-client";
import { fromPlain } from "../codecs.js";

export const DEBUG_TYPE = "mpp";

export interface MirrorRef {
    readonly root: string;
    readonly connection: string;
    readonly project: string;
}

export interface ActiveFile {
    readonly mirror: MirrorRef;
    readonly procedureName: string | undefined;
    readonly testFile?: string;
}

export type DebugConfigurationShape = Readonly<Record<string, unknown>>;

export function attachConfiguration(mirror: MirrorRef): DebugConfigurationShape {
    return {
        type: DEBUG_TYPE,
        request: "attach",
        name: `Attach to ${mirror.project}`,
        connection: mirror.connection,
        project: mirror.project,
        root: mirror.root,
    };
}

export function launchConfiguration(mirror: MirrorRef, procedureName: string, args: unknown): DebugConfigurationShape {
    return {
        type: DEBUG_TYPE,
        request: "launch",
        name: `Debug ${procedureName}`,
        connection: mirror.connection,
        project: mirror.project,
        root: mirror.root,
        procedureName,
        args,
    };
}

export function testLaunchConfiguration(
    mirror: MirrorRef,
    testFile: string,
    testNamePatterns?: readonly string[],
    launchId?: string,
): DebugConfigurationShape {
    return {
        type: DEBUG_TYPE,
        request: "launch",
        name: `Debug ${basename(testFile)}`,
        connection: mirror.connection,
        project: mirror.project,
        root: mirror.root,
        testFile,
        ...(testNamePatterns === undefined ? {} : { testNamePatterns: [...testNamePatterns] }),
        ...(launchId === undefined ? {} : { launchId }),
    };
}

function isTextList(value: unknown): boolean {
    return Array.isArray(value) && value.every((entry) => typeof entry === "string");
}

function text(configuration: DebugConfigurationShape, field: string): string | undefined {
    const value = configuration[field];
    return typeof value === "string" && value !== "" ? value : undefined;
}

function mirrorFor(
    configuration: DebugConfigurationShape,
    mirrors: readonly MirrorRef[],
    active: ActiveFile | undefined,
): MirrorRef | undefined {
    const root = text(configuration, "root");
    const project = text(configuration, "project");
    const connection = text(configuration, "connection");
    return (
        mirrors.find((mirror) => mirror.root === root) ??
        mirrors.find(
            (mirror) => mirror.project === project && (connection === undefined || mirror.connection === connection),
        ) ??
        (project === undefined ? active?.mirror : undefined) ??
        (mirrors.length === 1 && project === undefined ? mirrors[0] : undefined)
    );
}

export function completeConfiguration(
    configuration: DebugConfigurationShape,
    mirrors: readonly MirrorRef[],
    active: ActiveFile | undefined,
): DebugConfigurationShape | string {
    if (configuration.type === undefined && configuration.request === undefined) {
        if (active?.testFile !== undefined) {
            return testLaunchConfiguration(active.mirror, active.testFile);
        }
        if (active?.procedureName !== undefined) {
            return launchConfiguration(active.mirror, active.procedureName, {});
        }
        const mirror = active?.mirror ?? mirrors[0];
        return mirror === undefined
            ? "open a file of an MPP mirror, or add an mpp configuration to launch.json"
            : attachConfiguration(mirror);
    }
    const mirror = mirrorFor(configuration, mirrors, active);
    const filled: Record<string, unknown> = { ...configuration };
    const fill = (field: keyof MirrorRef): void => {
        if (text(configuration, field) === undefined && mirror !== undefined) {
            filled[field] = mirror[field];
        }
    };
    fill("connection");
    fill("project");
    fill("root");
    if (text(filled, "connection") === undefined || text(filled, "project") === undefined) {
        return "the debug configuration needs a connection and a project, and no MPP mirror in the workspace names them";
    }
    if (
        filled.request === "launch" &&
        text(filled, "procedureName") === undefined &&
        text(filled, "testFile") === undefined
    ) {
        if (active?.testFile !== undefined) {
            filled.testFile = active.testFile;
        } else if (active?.procedureName !== undefined) {
            filled.procedureName = active.procedureName;
        } else {
            return "a launch configuration needs a procedureName to call or a testFile to run";
        }
    }
    if (filled.testNamePatterns !== undefined && !isTextList(filled.testNamePatterns)) {
        return "testNamePatterns must be a list of regular expressions";
    }
    return filled;
}

export function argumentsOf(value: unknown): Document | undefined {
    let parsed = value;
    if (typeof value === "string") {
        try {
            parsed = JSON.parse(value);
        } catch {
            return undefined;
        }
    }
    if (parsed === undefined) {
        return {};
    }
    return typeof parsed === "object" && parsed !== null && !Array.isArray(parsed)
        ? (fromPlain(parsed) as Document)
        : undefined;
}
