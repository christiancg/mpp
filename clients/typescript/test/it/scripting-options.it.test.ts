import { beforeAll, describe, expect, test } from "vitest";
import { type Project, MiddlewarePhase, MiddlewareTarget, TriggerEvent } from "../../src/index.js";
import { serverIt } from "./server-it.js";

const it = serverIt({});
let shop: Project;

beforeAll(async () => {
    shop = it.client.project("script_options_it");
    await shop.create();
    await shop.collection("invoices").create();
});

describe("scripting options", () => {
    test("a trigger timeout is saved, listed and capped", async () => {
        await shop.procedures().save({ name: "slow_audit", script: "return true;" });
        const triggers = shop.collection("invoices").triggers();
        const created = [TriggerEvent.CREATED];
        await triggers.save({ name: "notify", procedureName: "slow_audit", events: created, timeoutMs: 15000 });
        await triggers.save({ name: "plain", procedureName: "slow_audit", events: created });
        const listed = await triggers.list();
        expect(listed.find((trigger) => trigger.name === "notify")?.timeoutMs).toBe(15000);
        expect(listed.find((trigger) => trigger.name === "plain")?.timeoutMs).toBe(0);
        const huge = triggers.save({
            name: "huge",
            procedureName: "slow_audit",
            events: created,
            timeoutMs: 86_400_000,
        });
        await expect(huge).rejects.toMatchObject({ rawCode: "400-14" });
    });

    test("middleware targets are saved and listed", async () => {
        await shop
            .procedures()
            .save({ name: "require_session", script: 'import { next } from "middleware";\nnext({});' });
        const match = {
            targets: [MiddlewareTarget.FILE],
            pathPrefix: "/admin",
            exclude: [{ targets: [MiddlewareTarget.FILE], pathPrefix: "/admin/public" }],
        };
        await shop.middlewares().save({
            name: "admin_only",
            phase: MiddlewarePhase.INGRESS,
            match,
            procedureName: "require_session",
        });
        const listed = await shop.middlewares().list();
        expect(listed.find((middleware) => middleware.name === "admin_only")?.match).toEqual(match);
    });
});
