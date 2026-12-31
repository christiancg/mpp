import { randomBytes } from "node:crypto";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { distinctFreePorts, ServerProcess } from "./world.js";

const SECRET = "vscode-suite-cluster-secret-of-32-plus-chars";

export async function startCluster(): Promise<ServerProcess[]> {
    const ports = await distinctFreePorts(3);
    const resourceKeyPath = join(mkdtempSync(join(tmpdir(), "mpp-cluster-key-")), "resources.key");
    writeFileSync(resourceKeyPath, `${randomBytes(32).toString("base64")}\n`, { mode: 0o600 });
    const node = (index: number): Record<string, string> => ({
        clusterEnabled: "true",
        clusterPort: String(ports[index]),
        clusterBindAddress: "127.0.0.1",
        clusterAdvertisedAddress: "127.0.0.1",
        clusterSeeds: index === 0 ? "" : `127.0.0.1:${ports[0] ?? 0}`,
        clusterExpectedSize: "3",
        clusterSecret: SECRET,
        resourceKeyPath,
        gossipIntervalMs: "500",
        suspectTimeoutMs: "2000",
        deadTimeoutMs: "4000",
        deadProbeIntervalMs: "1000",
        scriptRoutingEnabled: index === 2 ? "false" : "true",
        cacheMaxBytes: "96mb",
    });
    const nodes: ServerProcess[] = [];
    for (const index of [0, 1, 2]) {
        nodes.push(await ServerProcess.start(node(index), ports));
    }
    return nodes;
}
