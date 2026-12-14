package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.host.TestReports.assertAllPassed;
import static org.ccg.mpp.unit.simplejs.host.TestReports.errorMessage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ResourceValue;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.TestingHostBindings;
import org.junit.jupiter.api.Test;

public class NodeTestResourceDoublesTest {
    private static final String ECHO_SERVICE = """
            import net from "net";
            import resources from "resources";
            let conn;
            export async function start() {
                conn = await net.connect({ host: "db.internal", port: 5432 });
            }
            export async function echo(text) {
                await conn.write(resources.get("prefix") + text);
                const buffer = Buffer.alloc(64);
                const read = await conn.read(buffer);
                return buffer.subarray(0, read).toString();
            }
            export function stop() { conn.close(); return "closed"; }
            """;

    private record FakeResources(Map<String, String> services) implements ResourceAccess {
        @Override
        public ResourceValue get(String name) {
            return "token".equals(name) ? new ResourceValue.Secret(new JsonString("sk_live_abcdef")) : null;
        }

        @Override
        public boolean has(String name) {
            return services.containsKey(name);
        }

        @Override
        public List<String> names() {
            return services.keySet().stream().sorted().toList();
        }

        @Override
        public String serviceSource(String name) {
            return services.get(name);
        }
    }

    private record ResourceHost(TestingHostBindings delegate, ResourceAccess resources) implements HostBindings {
        @Override
        public JsonObject args() {
            return delegate.args();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public Consumer<String> console() {
            return delegate.console();
        }

        @Override
        public ResourceLimits limits() {
            return delegate.limits();
        }

        @Override
        public boolean runsTests() {
            return delegate.runsTests();
        }

        @Override
        public NetLimits netLimits() {
            return delegate.netLimits();
        }
    }

    private static ScriptResult run(boolean runsTests, String script) {
        return new SimpleJs().run(script, new ResourceHost(TestingHostBindings.testing().withRunsTests(runsTests),
                new FakeResources(Map.of("echoPool", ECHO_SERVICE))));
    }

    @Test
    public void test_mock_resource_answers_configs_secrets_and_service_stubs() {
        assertAllPassed(run(true, """
                import { test, mock } from "node:test";
                import assert from "node:assert/strict";
                import resources from "resources";
                test("doubles", async () => {
                    mock.resource("flags", { beta: true });
                    mock.resource("apiKey", "sk_test_1");
                    mock.resource("pgPool", { query: (sql) => [sql], fail() { throw new Error("down"); } });
                    assert.equal(resources.get("flags").beta, true);
                    assert.equal(resources.get("apiKey"), "sk_test_1");
                    const pool = resources.get("pgPool");
                    const pending = pool.query("select 1");
                    assert.ok(pending instanceof Promise);
                    assert.deepEqual(await pending, ["select 1"]);
                    await assert.rejects(pool.fail(), { message: "down" });
                    assert.equal(resources.has("pgPool"), true);
                    assert.deepEqual(resources.names(), ["apiKey", "echoPool", "flags", "pgPool"]);
                    const second = mock.resource("flags", { beta: false });
                    assert.equal(resources.get("flags").beta, false);
                    second.restore();
                    assert.equal(resources.get("flags").beta, true);
                    mock.reset();
                    assert.throws(() => resources.get("flags"), { message: "resources: no resource 'flags'" });
                    assert.throws(() => mock.resource(1, {}), { code: "ERR_INVALID_ARG_TYPE" });
                });
                """));
    }

    @Test
    public void test_instantiate_runs_the_service_module_against_the_test_doubles() {
        assertAllPassed(run(true,
                """
                        import { test, mock } from "node:test";
                        import assert from "node:assert/strict";
                        import resources from "resources";
                        test("echo through a net double", async () => {
                            mock.resource("prefix", "> ");
                            mock.net((socket) => {
                                (async () => {
                                    const buffer = Buffer.alloc(64);
                                    const read = await socket.read(buffer);
                                    await socket.write(buffer.subarray(0, read));
                                })();
                            });
                            const service = resources.instantiate("echoPool");
                            await service.start();
                            assert.equal(await service.echo("ping"), "> ping");
                            assert.equal(service.stop(), "closed");
                            assert.throws(() => resources.instantiate("missingPool"), { message: "resources: no service 'missingPool'" });
                        });
                        """));
    }

    @Test
    public void test_instantiate_is_refused_outside_tests() {
        final var result = run(false, """
                import resources from "resources";
                try { resources.instantiate("echoPool"); return "ran"; } catch (e) { return e.name + ": " + e.message; }
                """);

        assertEquals("TypeError: resources.instantiate is available only in tests",
                result.getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_failure_message_quoting_a_secret_is_masked_in_the_report() {
        final var result = run(true, """
                import { test } from "node:test";
                import assert from "node:assert/strict";
                import resources from "resources";
                test("leaks", () => { assert.equal(resources.get("token"), "something else"); });
                """);

        final var message = errorMessage(result, "leaks");
        assertTrue(message.contains("[secret:token]"), message);
        assertFalse(message.contains("sk_live_abcdef"), message);
    }
}
