import { spawn, type ChildProcess } from "node:child_process";
import { closeSync, existsSync, mkdtempSync, openSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { connect, createServer } from "node:net";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";

export const ADMIN = "admin";
export const PASSWORD = "Tst-Admin-9xQ2mV";
const STARTUP_MS = 90_000;
const STOP_MS = 30_000;
const DEFAULT_JAR = join(import.meta.dirname, "..", "..", "..", "..", "target", "mpp.jar");

function freePort(): Promise<number> {
    return new Promise((resolvePort, reject) => {
        const probe = createServer();
        probe.once("error", reject);
        probe.listen(0, "127.0.0.1", () => {
            const address = probe.address();
            const port = typeof address === "object" && address !== null ? address.port : 0;
            probe.close(() => {
                resolvePort(port);
            });
        });
    });
}

async function portOutside(taken: ReadonlySet<string>): Promise<number> {
    let port = await freePort();
    while (taken.has(String(port))) {
        port = await freePort();
    }
    return port;
}

function accepts(port: number): Promise<boolean> {
    return new Promise((resolveAccepts) => {
        const socket = connect({ host: "localhost", port });
        socket.once("connect", () => {
            socket.destroy();
            resolveAccepts(true);
        });
        socket.once("error", () => {
            socket.destroy();
            resolveAccepts(false);
        });
    });
}

export class ServerProcess {
    readonly port: number;
    readonly workDir: string;
    readonly #process: ChildProcess;
    #exited = false;

    private constructor(port: number, workDir: string, process: ChildProcess) {
        this.port = port;
        this.workDir = workDir;
        this.#process = process;
        process.once("exit", () => {
            this.#exited = true;
        });
    }

    static async start(overrides: Record<string, string> = {}, avoid: readonly number[] = []): Promise<ServerProcess> {
        const workDir = mkdtempSync(join(tmpdir(), "mpp-it-"));
        const port = await portOutside(new Set([...Object.values(overrides), ...avoid.map(String)]));
        const config: Record<string, string> = {
            port: String(port),
            dataPath: "db",
            logPath: "logs",
            defaultAdminPassword: PASSWORD,
            cacheMaxBytes: "128Mb",
            httpPort: "0",
            ...overrides,
        };
        writeFileSync(
            join(workDir, "mpp.cfg"),
            Object.entries(config)
                .map(([key, value]) => `${key}=${value}\n`)
                .join(""),
        );
        return ServerProcess.#launch(port, workDir);
    }

    static async #launch(port: number, workDir: string): Promise<ServerProcess> {
        const jar = resolve(process.env.MPP_JAR ?? DEFAULT_JAR);
        if (!existsSync(jar)) {
            throw new Error(`no server jar at ${jar}; run mvn package -DskipTests at the repository root`);
        }
        const output = openSync(join(workDir, "server.out"), "a");
        const child = spawn("java", ["-Xmx512m", "-XX:+UseG1GC", "-jar", jar], {
            cwd: workDir,
            stdio: ["ignore", output, output],
        });
        closeSync(output);
        const server = new ServerProcess(port, workDir, child);
        await server.#awaitPort();
        return server;
    }

    output(): string {
        return readFileSync(join(this.workDir, "server.out"), "utf8");
    }

    kill(): void {
        this.#process.kill("SIGKILL");
    }

    async restartKilled(): Promise<ServerProcess> {
        await this.#exit();
        return ServerProcess.#launch(this.port, this.workDir);
    }

    suspend(): void {
        this.#process.kill("SIGSTOP");
    }

    resume(): void {
        this.#process.kill("SIGCONT");
    }

    async stop(): Promise<void> {
        if (!this.#exited) {
            const exited = this.#exit();
            this.#process.kill("SIGTERM");
            const timer = setTimeout(() => this.#process.kill("SIGKILL"), STOP_MS);
            await exited;
            clearTimeout(timer);
        }
        rmSync(this.workDir, { recursive: true, force: true });
    }

    async #exit(): Promise<void> {
        if (!this.#exited) {
            await new Promise((resolveExit) => this.#process.once("exit", resolveExit));
        }
    }

    async #awaitPort(): Promise<void> {
        const deadline = Date.now() + STARTUP_MS;
        while (Date.now() < deadline) {
            if (this.#exited) {
                throw new Error(`the server exited: ${this.output()}`);
            }
            if (await accepts(this.port)) {
                return;
            }
            await new Promise((resolveWait) => setTimeout(resolveWait, 200));
        }
        this.#process.kill("SIGKILL");
        throw new Error(`the server did not open port ${this.port} within ${STARTUP_MS} ms`);
    }
}
