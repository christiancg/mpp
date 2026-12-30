import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { baseUrlOf, fillPath, listenerOf, send } from "../../src/core/http-probe.js";
import { freePort, MirrorHarness, serverIt } from "./support.js";

let httpPort = 0;
const it = serverIt(async () => {
    httpPort = await freePort();
    return { httpPort: String(httpPort) };
});
const PROJECT = "probe_shop";
let mirror: MirrorHarness;
let baseUrl: string;

function body(result: { body: Uint8Array }): string {
    return Buffer.from(result.body).toString("utf8");
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project
        .procedures()
        .save({ name: "greet", source: 'import args from "args";\nreturn { hello: args.pathParams.name };' });
    await project.entrypoints().save({ name: "greet", method: "GET", path: "/greet/{name}", procedureName: "greet" });
    mirror = new MirrorHarness(it.client, PROJECT);
    await mirror.pull();
    baseUrl = baseUrlOf("localhost", listenerOf((await it.client.serverInfo()).raw));
});

afterAll(() => {
    mirror.dispose();
});

describe("seeing a pushed change over HTTP", () => {
    test("the listener the probe uses is the server's HTTP port", () => {
        expect(baseUrl).toBe(`http://localhost:${httpPort}`);
    });

    test("a pushed procedure change shows in the entrypoint's next response", async () => {
        const path = fillPath(`/${PROJECT}/greet/{name}`, { name: "ana" });
        const before = await send({ baseUrl, method: "GET", path });
        expect(before.status).toBe(200);
        expect(JSON.parse(body(before))).toEqual({ hello: "ana" });

        await mirror.write(
            "procedures/greet.js",
            'import args from "args";\nreturn { hello: args.pathParams.name, edited: true };',
        );
        expect((await mirror.push()).outcomes[0]).toMatchObject({ kind: "pushed" });
        const after = await send({ baseUrl, method: "GET", path });
        expect(JSON.parse(body(after))).toEqual({ hello: "ana", edited: true });
        expect(after.headers["content-type"]?.[0]).toContain("json");
    });

    test("a pushed file is served by a pushed static mount", async () => {
        await mirror.write("files/static/app.txt", "served");
        await mirror.write("mounts/static.json", JSON.stringify({ pathPrefix: "/static", directory: "/static" }));
        const outcomes = (await mirror.push()).outcomes;
        expect(outcomes.map((outcome) => [outcome.path, outcome.kind])).toEqual([
            ["mounts/static.json", "pushed"],
            ["files/static/app.txt", "pushed"],
        ]);
        const served = await send({ baseUrl, method: "GET", path: `/${PROJECT}/static/app.txt` });
        expect(served.status).toBe(200);
        expect(body(served)).toBe("served");
    });

    test("an unknown path answers 404", async () => {
        expect((await send({ baseUrl, method: "GET", path: `/${PROJECT}/nothing-here` })).status).toBe(404);
    });
});
