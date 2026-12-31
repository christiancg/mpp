import { dirname, join } from "node:path";
import type ts from "typescript";
import {
    ARGS_DECLARATION,
    ARGS_TYPES_FOLDER,
    RESOURCES_DECLARATION,
    RESOURCES_TYPES_FOLDER,
    TYPES_FOLDER,
} from "./js-project.js";
import { isIdentifier } from "./layout.js";
import { argsDeclaration } from "./procedure-args.js";
import { LENIENT_DECLARATION, STRICT_DECLARATION } from "./resource-types.js";

type TypeScript = typeof ts;

const TOP_LEVEL_RETURN = 1108;
const SCRIPT_SUFFIX = ".js";
const ARGS_MODULE = "args";
const RESOURCES_MODULE = "resources";
const LENIENT_FOLDERS = ["tests/", "shared/"];
const PROCEDURES_FOLDER = "procedures";

type ResolveModuleNameLiterals = NonNullable<ts.LanguageServiceHost["resolveModuleNameLiterals"]>;

interface RegionDiagnostics {
    readonly diagnostics: ts.Diagnostic[];
    readonly spans: ts.TextSpan[];
}

interface RegionLanguageService extends ts.LanguageService {
    getRegionSemanticDiagnostics?(fileName: string, ranges: ts.TextRange[]): RegionDiagnostics | undefined;
}

export function withoutTopLevelReturn<D extends { readonly code: number }>(diagnostics: readonly D[]): D[] {
    return diagnostics.filter((diagnostic) => diagnostic.code !== TOP_LEVEL_RETURN);
}

export function checkReturnedExpressions(typescript: TypeScript, program: ts.Program, fileName: string): void {
    const checker = program.getTypeChecker();
    const opensScope = (node: ts.Node): boolean =>
        typescript.isFunctionLike(node) || typescript.isClassStaticBlockDeclaration(node);
    const resolveCalls = (node: ts.Node): void => {
        if (opensScope(node)) {
            return;
        }
        if (typescript.isCallLikeExpression(node)) {
            checker.getResolvedSignature(node);
        }
        typescript.forEachChild(node, resolveCalls);
    };
    const visit = (node: ts.Node): void => {
        if (opensScope(node)) {
            return;
        }
        if (typescript.isReturnStatement(node) && node.expression !== undefined) {
            resolveCalls(node.expression);
            checker.getTypeAtLocation(node.expression);
            return;
        }
        typescript.forEachChild(node, visit);
    };
    const source = program.getSourceFile(fileName);
    if (source !== undefined) {
        visit(source);
    }
}

function withSlashes(path: string): string {
    return path.replaceAll("\\", "/");
}

export interface ArgsFiles {
    exists(path: string): boolean;
    write(path: string, content: string): void;
}

function ownDeclaration(mirror: string, relative: string): string | undefined {
    const procedures = `${PROCEDURES_FOLDER}/`;
    const name = relative.slice(procedures.length, relative.length - SCRIPT_SUFFIX.length);
    return relative.startsWith(procedures) && relative.endsWith(SCRIPT_SUFFIX) && isIdentifier(name)
        ? `${mirror}${ARGS_TYPES_FOLDER}/${name}.d.ts`
        : undefined;
}

function created(files: ArgsFiles, path: string): boolean {
    try {
        files.write(path, argsDeclaration([]));
        return true;
    } catch {
        return false;
    }
}

export function argsDeclarationFor(root: string, containingFile: string, files: ArgsFiles): string | undefined {
    const mirror = `${withSlashes(root)}/`;
    const file = withSlashes(containingFile);
    const generic = `${mirror}${ARGS_DECLARATION}`;
    if (!file.startsWith(mirror) || !files.exists(generic)) {
        return undefined;
    }
    const own = ownDeclaration(mirror, file.slice(mirror.length));
    return own !== undefined && (files.exists(own) || created(files, own)) ? own : generic;
}

export function resourcesDeclarationFor(root: string, containingFile: string, files: ArgsFiles): string | undefined {
    const mirror = `${withSlashes(root)}/`;
    const file = withSlashes(containingFile);
    const generic = `${mirror}${RESOURCES_DECLARATION}`;
    if (!file.startsWith(mirror) || !files.exists(generic)) {
        return undefined;
    }
    const relative = file.slice(mirror.length);
    const lenient = LENIENT_FOLDERS.some((folder) => relative.startsWith(folder));
    const own = `${mirror}${RESOURCES_TYPES_FOLDER}/${lenient ? LENIENT_DECLARATION : STRICT_DECLARATION}`;
    return files.exists(own) ? own : generic;
}

export function resolvingModules(
    typescript: TypeScript,
    root: string,
    files: ArgsFiles,
    resolve: ResolveModuleNameLiterals,
): ResolveModuleNameLiterals {
    return (literals, containingFile, ...rest) => {
        const resolved = resolve(literals, containingFile, ...rest);
        const declarations = new Map([
            [ARGS_MODULE, argsDeclarationFor(root, containingFile, files)],
            [RESOURCES_MODULE, resourcesDeclarationFor(root, containingFile, files)],
        ]);
        return literals.map((literal, index) => {
            const declaration = declarations.get(literal.text);
            return declaration === undefined
                ? (resolved[index] ?? { resolvedModule: undefined })
                : {
                      resolvedModule: {
                          resolvedFileName: declaration,
                          extension: typescript.Extension.Dts,
                          isExternalLibraryImport: false,
                      },
                  };
        });
    };
}

export function argsFilesOn(host: Pick<ts.System, "fileExists" | "createDirectory" | "writeFile">): ArgsFiles {
    return {
        exists: (path) => host.fileExists(path),
        write: (path, content) => {
            host.createDirectory(dirname(path));
            host.writeFile(path, content);
        },
    };
}

export function init({ typescript }: { typescript: TypeScript }): ts.server.PluginModule {
    let created: ts.server.PluginCreateInfo | undefined;
    return {
        create: (info) => {
            created = info;
            return decorate(typescript, info);
        },
        onConfigurationChanged: () => {
            if (created !== undefined) {
                rereadGeneratedTypes(created);
            }
        },
    };
}

function rereadGeneratedTypes({ project, serverHost }: ts.server.PluginCreateInfo): void {
    const mirror = `${withSlashes(project.getCurrentDirectory())}/`;
    const folders = [`${mirror}${ARGS_TYPES_FOLDER}/`, `${mirror}${RESOURCES_TYPES_FOLDER}/`];
    const reread = project
        .getFileNames()
        .filter((file) => folders.some((folder) => withSlashes(file).startsWith(folder)) && serverHost.fileExists(file))
        .map((file) => project.getScriptInfo(file))
        .filter((script) => script !== undefined && !script.isScriptOpen() && script.reloadFromFile());
    if (reread.length > 0) {
        project.refreshDiagnostics();
    }
}

function decorate(typescript: TypeScript, info: ts.server.PluginCreateInfo): RegionLanguageService {
    const service: RegionLanguageService = info.languageService;
    const root = info.project.getCurrentDirectory();
    const types = join(root, TYPES_FOLDER);
    const host = info.languageServiceHost;
    const resolve = host.resolveModuleNameLiterals?.bind(host);
    if (resolve !== undefined) {
        host.resolveModuleNameLiterals = resolvingModules(typescript, root, argsFilesOn(info.serverHost), resolve);
    }
    const prepared = (fileName: string): boolean => {
        if (!fileName.endsWith(SCRIPT_SUFFIX) || !info.serverHost.directoryExists(types)) {
            return false;
        }
        const program = service.getProgram();
        if (program !== undefined) {
            checkReturnedExpressions(typescript, program, fileName);
        }
        return true;
    };
    return {
        ...service,
        getSemanticDiagnostics(fileName) {
            const mirrored = prepared(fileName);
            const found = service.getSemanticDiagnostics(fileName);
            return mirrored ? withoutTopLevelReturn(found) : found;
        },
        getSuggestionDiagnostics(fileName) {
            prepared(fileName);
            return service.getSuggestionDiagnostics(fileName);
        },
        getRegionSemanticDiagnostics(fileName, ranges) {
            const mirrored = prepared(fileName);
            const found = service.getRegionSemanticDiagnostics?.(fileName, ranges);
            return found !== undefined && mirrored
                ? { ...found, diagnostics: withoutTopLevelReturn(found.diagnostics) }
                : found;
        },
    };
}
