package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostModuleRegistry;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class NodeModulesTest {
    @Test
    public void test_every_module_imports_by_its_bare_and_node_prefixed_name() {
        assertRun("[\"function\",\"object\",\"object\",\"object\",\"object\",true,true,true,true,true]", """
                import events from "events";
                import util from "util";
                import url from "url";
                import querystring from "querystring";
                import crypto from "crypto";
                import nodeEvents from "node:events";
                import nodeUtil from "node:util";
                import nodeUrl from "node:url";
                import nodeQuerystring from "node:querystring";
                import nodeCrypto from "node:crypto";
                return JSON.stringify([typeof events, typeof util, typeof url, typeof querystring, typeof crypto,
                    events === nodeEvents, util === nodeUtil, url === nodeUrl, querystring === nodeQuerystring,
                    crypto === nodeCrypto]);
                """);
    }

    @Test
    public void test_named_imports_read_the_static_members_of_a_class_export() {
        assertRun("[\"function\",\"function\",true,\"function\"]", """
                import EventEmitter, { once, EventEmitter as Named, getEventListeners } from "events";
                return JSON.stringify([typeof once, typeof getEventListeners, Named === EventEmitter,
                    typeof EventEmitter]);
                """);
    }

    @Test
    public void test_a_namespace_import_of_a_class_export_carries_its_enumerable_statics_and_default() {
        assertRun("[true,\"function\",false]", """
                import * as events from "node:events";
                return JSON.stringify([events.default === events.EventEmitter, typeof events.once,
                    Object.keys(events).includes("prototype")]);
                """);
    }

    @Test
    public void test_dynamic_import_shares_the_instance_of_the_static_import() {
        assertRun("[true,true,\"function\"]", """
                import util from "util";
                const dynamic = await import("node:util");
                const crypto = await import("crypto");
                return JSON.stringify([dynamic.default === util, dynamic.inspect === util.inspect,
                    typeof crypto.createHash]);
                """);
    }

    @Test
    public void test_a_named_import_a_module_does_not_export_is_undefined() {
        assertRun("\"undefined\"", """
                import { notThere } from "events";
                return JSON.stringify(typeof notThere);
                """);
    }

    @Test
    public void test_each_run_gets_its_own_module_instances() {
        final var script = """
                import EventEmitter from "events";
                EventEmitter.defaultMaxListeners += 1;
                return EventEmitter.defaultMaxListeners;
                """;
        final var first = new SimpleJs().run(script, SimpleHostBindings.empty());
        final var second = new SimpleJs().run(script, SimpleHostBindings.empty());
        assertEquals(first.getValue(), second.getValue());
    }

    @Test
    public void test_the_specifiers_are_reserved_from_host_modules() {
        for (final var name : new String[]{"events", "util", "url", "querystring", "crypto"}) {
            assertTrue(HostModuleRegistry.RESERVED.contains(name), name);
            assertTrue(HostModuleRegistry.RESERVED.contains("node:" + name), name);
        }
    }

    @Test
    public void test_url_imports_querystring_through_the_same_resolver() {
        assertRun("{\"a\":[\"1\",\"2\"]}", """
                import url from "url";
                return JSON.stringify({ ...url.parse("http://x/?a=1&a=2", true).query });
                """);
    }
}
