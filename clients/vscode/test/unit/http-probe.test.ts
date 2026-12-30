import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import {
    baseUrlOf,
    fillPath,
    HttpListenerOffError,
    listenerOf,
    MAX_DISPLAYED_BODY_BYTES,
    parametersOf,
    send,
} from "../../src/core/http-probe.js";

let server: Server;
let base: string;
let handler: (request: IncomingMessage, response: ServerResponse, body: string) => void;

beforeEach(async () => {
    server = createServer((request, response) => {
        let body = "";
        request.on("data", (chunk: Buffer) => {
            body += chunk.toString("utf8");
        });
        request.on("end", () => {
            handler(request, response, body);
        });
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const address = server.address();
    base = `http://127.0.0.1:${typeof address === "object" && address !== null ? address.port : 0}`;
});

afterEach(async () => {
    server.closeAllConnections();
    await new Promise((resolve) => server.close(resolve));
});

describe("listener and paths", () => {
    test("the listener comes from SERVER_INFO's http field", () => {
        expect(listenerOf({ http: { port: 8990, tlsEnabled: true } })).toEqual({ port: 8990, tls: true });
        expect(listenerOf({ http: { port: 8990 } })).toEqual({ port: 8990, tls: false });
        expect(() => listenerOf({})).toThrow(HttpListenerOffError);
        expect(() => listenerOf({ http: { port: 0 } })).toThrow(/HTTP listener is off/);
    });

    test("base URLs", () => {
        expect(baseUrlOf("localhost", { port: 8990, tls: false })).toBe("http://localhost:8990");
        expect(baseUrlOf("::1", { port: 443, tls: true })).toBe("https://[::1]:443");
    });

    test("template parameters are found and filled, encoded", () => {
        expect(parametersOf("/shop/orders/{id}/lines/{line}")).toEqual(["id", "line"]);
        expect(fillPath("/shop/orders/{id}/{missing}", { id: "a b/c" })).toBe("/shop/orders/a%20b%2Fc/");
    });
});

describe("send", () => {
    test("returns status, headers and body, and sends the body", async () => {
        handler = (request, response, body) => {
            response.setHeader("content-type", "application/json");
            response.setHeader("set-cookie", ["a=1", "b=2"]);
            response.setHeader("x-tag", ["one", "two"]);
            response.writeHead(201, "Created");
            response.end(JSON.stringify({ method: request.method, url: request.url, body }));
        };
        const result = await send({
            baseUrl: base,
            method: "POST",
            path: "/shop/x",
            body: '{"a":1}',
            headers: { "content-type": "application/json" },
        });
        expect(result.status).toBe(201);
        expect(result.statusText).toBe("Created");
        expect(result.headers["content-type"]).toEqual(["application/json"]);
        expect(result.headers["set-cookie"]).toEqual(["a=1", "b=2"]);
        expect(result.headers["x-tag"]).toEqual(["one", "two"]);
        expect(JSON.parse(Buffer.from(result.body).toString("utf8"))).toEqual({
            method: "POST",
            url: "/shop/x",
            body: '{"a":1}',
        });
        expect(result.truncated).toBe(false);
        expect(result.durationMs).toBeGreaterThanOrEqual(0);
    });

    test("a large body is cut at the display cap", async () => {
        handler = (_request, response) => {
            response.writeHead(200);
            response.end(Buffer.alloc(MAX_DISPLAYED_BODY_BYTES + 10, 65));
        };
        const result = await send({ baseUrl: base, method: "GET", path: "/big" });
        expect(result.truncated).toBe(true);
        expect(result.body.length).toBe(MAX_DISPLAYED_BODY_BYTES);
    });

    test("a server that never answers times out", async () => {
        handler = () => undefined;
        await expect(send({ baseUrl: base, method: "GET", path: "/slow", timeoutMs: 100 })).rejects.toThrow(
            /no response from .* within 100 ms/,
        );
    });

    test("a refused connection is an error", async () => {
        await expect(send({ baseUrl: "http://127.0.0.1:1", method: "GET", path: "/" })).rejects.toThrow();
    });

    test("an https base uses TLS options", async () => {
        await expect(
            send({
                baseUrl: base.replace("http:", "https:"),
                method: "GET",
                path: "/",
                insecure: true,
                ca: "x",
                timeoutMs: 500,
            }),
        ).rejects.toThrow();
    });
});
