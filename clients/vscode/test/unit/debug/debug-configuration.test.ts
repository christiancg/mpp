import { GeoPoint } from "mpp-client";
import { describe, expect, test } from "vitest";
import {
    argumentsOf,
    attachConfiguration,
    completeConfiguration,
    launchConfiguration,
    testLaunchConfiguration,
    type MirrorRef,
} from "../../../src/core/debug/debug-configuration.js";

const SHOP: MirrorRef = { root: "/work/shop", connection: "local", project: "shop" };
const BLOG: MirrorRef = { root: "/work/blog", connection: "prod", project: "blog" };

describe("debug configurations", () => {
    test("attach and launch configurations name the mirror", () => {
        expect(attachConfiguration(SHOP)).toEqual({
            type: "mpp",
            request: "attach",
            name: "Attach to shop",
            connection: "local",
            project: "shop",
            root: "/work/shop",
        });
        expect(launchConfiguration(SHOP, "quote", { n: 1 })).toMatchObject({
            request: "launch",
            name: "Debug quote",
            procedureName: "quote",
            args: { n: 1 },
        });
    });

    test("an empty configuration launches the open procedure, or attaches to the open or first mirror", () => {
        expect(completeConfiguration({}, [SHOP], { mirror: SHOP, procedureName: "quote" })).toMatchObject({
            request: "launch",
            procedureName: "quote",
            args: {},
        });
        expect(completeConfiguration({}, [SHOP, BLOG], { mirror: BLOG, procedureName: undefined })).toMatchObject({
            request: "attach",
            project: "blog",
        });
        expect(completeConfiguration({}, [SHOP], undefined)).toMatchObject({ request: "attach", project: "shop" });
        expect(completeConfiguration({}, [], undefined)).toMatch(/open a file of an MPP mirror/);
    });

    test("missing fields are taken from the matching mirror", () => {
        const byProject = completeConfiguration({ type: "mpp", request: "attach", project: "blog" }, [SHOP, BLOG], {
            mirror: SHOP,
            procedureName: undefined,
        });
        expect(byProject).toMatchObject({ connection: "prod", root: "/work/blog" });
        const byRoot = completeConfiguration(
            { type: "mpp", request: "attach", root: "/work/shop" },
            [SHOP, BLOG],
            undefined,
        );
        expect(byRoot).toMatchObject({ connection: "local", project: "shop" });
        const byActive = completeConfiguration({ type: "mpp", request: "attach" }, [SHOP, BLOG], {
            mirror: BLOG,
            procedureName: undefined,
        });
        expect(byActive).toMatchObject({ project: "blog" });
        const single = completeConfiguration({ type: "mpp", request: "attach", connection: "" }, [SHOP], undefined);
        expect(single).toMatchObject({ connection: "local", project: "shop", root: "/work/shop" });
        const explicit = completeConfiguration(
            { type: "mpp", request: "attach", connection: "other", project: "shop" },
            [SHOP],
            undefined,
        );
        expect(explicit).toEqual({ type: "mpp", request: "attach", connection: "other", project: "shop" });
    });

    test("a configuration nothing can complete is refused", () => {
        expect(completeConfiguration({ type: "mpp", request: "attach" }, [SHOP, BLOG], undefined)).toMatch(
            /needs a connection and a project/,
        );
        expect(completeConfiguration({ type: "mpp", request: "launch" }, [SHOP], undefined)).toMatch(
            /needs a procedureName to call or a testFile to run/,
        );
        expect(
            completeConfiguration({ type: "mpp", request: "launch" }, [SHOP], { mirror: SHOP, procedureName: "quote" }),
        ).toMatchObject({ procedureName: "quote" });
    });

    test("a test file launches by its path in the mirror, from the configuration or the open file", () => {
        expect(testLaunchConfiguration(SHOP, "tests/pricing.test.js", ["^a$"], "l-1")).toEqual({
            type: "mpp",
            request: "launch",
            name: "Debug pricing.test.js",
            connection: "local",
            project: "shop",
            root: "/work/shop",
            testFile: "tests/pricing.test.js",
            testNamePatterns: ["^a$"],
            launchId: "l-1",
        });
        expect(testLaunchConfiguration(SHOP, "tests/a.test.js")).not.toHaveProperty("launchId");
        const active = { mirror: SHOP, procedureName: undefined, testFile: "tests/pricing.test.js" };
        expect(completeConfiguration({}, [SHOP], active)).toMatchObject({ testFile: "tests/pricing.test.js" });
        expect(completeConfiguration({ type: "mpp", request: "launch" }, [SHOP], active)).toMatchObject({
            testFile: "tests/pricing.test.js",
        });
        expect(
            completeConfiguration({ type: "mpp", request: "launch", testFile: "tests/x.test.js" }, [SHOP], undefined),
        ).toMatchObject({ testFile: "tests/x.test.js", project: "shop" });
        expect(
            completeConfiguration(
                { type: "mpp", request: "launch", testFile: "tests/x.test.js", testNamePatterns: "^a$" },
                [SHOP],
                undefined,
            ),
        ).toMatch(/testNamePatterns must be a list/);
    });

    test("arguments are a JSON object, text or not, with custom values decoded", () => {
        expect(argumentsOf('{"n": 2}')).toEqual({ n: 2 });
        expect(argumentsOf({ at: "#geo(1,2)" })).toEqual({ at: GeoPoint.of(1, 2) });
        expect(argumentsOf(undefined)).toEqual({});
        expect(argumentsOf("[1]")).toBeUndefined();
        expect(argumentsOf("{")).toBeUndefined();
        expect(argumentsOf(null)).toBeUndefined();
    });
});
