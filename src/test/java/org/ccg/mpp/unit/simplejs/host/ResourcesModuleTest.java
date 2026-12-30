package org.ccg.mpp.unit.simplejs.host;

import static org.ccg.mpp.test.ResourceFixtures.save;
import static org.ccg.mpp.test.SharedModuleFixtures.everywhere;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.builtins.NativeDepth;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.BeforeTriggerHostBindings;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.EnforcingResourceAccess;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.PipelineHostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ResourceAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ResourceValue;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.ServiceEndpoint;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ResourcesModuleTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OTHER = "rmt_other_project";
    private static final SimpleJs SIMPLE_JS = new SimpleJs();
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(OTHER));
        ResourceFixtures.installKey();
    }

    @AfterAll
    static void tearDown() throws Exception {
        ResourceFixtures.clear(PROJECT);
        SharedModuleFixtures.clear();
        ResourceFixtures.restoreKey();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        ResourceFixtures.clear(PROJECT);
        SharedModuleFixtures.clear();
        assertInstanceOf(SaveResourceResponse.class,
                save(PROJECT, "flags", "CONFIG", "{\"beta\":true,\"nested\":{\"depth\":2},\"list\":[1,{\"x\":1}]}"));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "stripeKey", "SECRET", "\"sk_live_12345\""));
        assertInstanceOf(SaveResourceResponse.class,
                save(PROJECT, "dbLogin", "SECRET", "{\"user\":\"admin\",\"password\":\"hunter22\"}"));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "oldFlags", "CONFIG", "1", false));
    }

    static ScriptResult runIn(String project, String script) {
        final var access = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, project);
        return SIMPLE_JS.run(script,
                ProjectHostBindings.of(null, access, null, ProjectHostBindings.limitsFromConfiguration(), null));
    }

    static String text(String script) {
        final var result = runIn(PROJECT, script);
        assertFalse(result.isError(), result::getErrorMessage);
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_a_config_is_a_deep_frozen_copy_of_its_value() {
        assertEquals("true|2|1|true", text("""
                import resources from 'resources';
                const flags = resources.get('flags');
                const frozen = Object.isFrozen(flags) && Object.isFrozen(flags.nested)
                    && Object.isFrozen(flags.list) && Object.isFrozen(flags.list[1]);
                return [flags.beta, flags.nested.depth, flags.list[1].x, frozen].join('|');
                """));
        assertEquals("TypeError|false", text("""
                import resources from 'resources';
                const flags = resources.get('flags');
                let name = 'none';
                try { flags.nested.depth = 3; } catch (e) { name = e.name; }
                return name + '|' + (resources.get('flags') === flags);
                """));
    }

    @Test
    public void test_a_secret_is_always_a_string_and_a_non_string_value_is_its_json_text() {
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "pin", "SECRET", "4321"));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "enabledFlag", "SECRET", "true"));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "hosts", "SECRET", "[\"a\",2]"));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "quoted", "SECRET", "\"say \\\"hi\\\"\""));
        assertEquals("sk_live_12345|{\"user\":\"admin\",\"password\":\"hunter22\"}|4321|true|[\"a\",2]|say \"hi\"",
                text("""
                        import { get } from 'resources';
                        return ['stripeKey', 'dbLogin', 'pin', 'enabledFlag', 'hosts', 'quoted'].map(get).join('|');
                        """));
        assertEquals("string,string,string,string,string,string|admin|hunter22",
                text("""
                        import { get } from 'resources';
                        const types = ['stripeKey', 'dbLogin', 'pin', 'enabledFlag', 'hosts', 'quoted'].map((n) => typeof get(n));
                        const login = JSON.parse(get('dbLogin'));
                        return [types.join(','), login.user, login.password].join('|');
                        """));
    }

    @Test
    public void test_has_and_names_list_only_enabled_resources() {
        assertEquals("true|true|false|false|false|dbLogin,flags,stripeKey", text("""
                import resources from 'resources';
                return [resources.has('flags'), resources.has('stripeKey'), resources.has('oldFlags'),
                    resources.has('missing'), resources.has('../flags'), resources.names().join(',')].join('|');
                """));
    }

    @Test
    public void test_an_unknown_or_disabled_name_throws() {
        assertEquals("resources: no resource 'missing'|resources: no resource 'oldFlags'", text("""
                import resources from 'resources';
                const messages = [];
                for (const name of ['missing', 'oldFlags']) {
                    try { resources.get(name); } catch (e) { messages.push(e.message); }
                }
                return messages.join('|');
                """));
        assertEquals("TypeError", text("""
                import resources from 'resources';
                try { resources.get(42); return 'none'; } catch (e) { return e.name; }
                """));
    }

    @Test
    public void test_a_secret_that_cannot_be_unsealed_throws_instead_of_answering_undefined() {
        resourceKey.install(SealingKey.generate());
        try {
            final var result = runIn(PROJECT,
                    "import resources from 'resources'; const v = resources.get('stripeKey'); return typeof v;");
            assertTrue(result.isError());
            assertEquals("Error", result.getErrorName());
            assertEquals("resources: secret 'stripeKey' cannot be unsealed", result.getErrorMessage());
            assertEquals("true", text("import resources from 'resources'; return String(resources.has('stripeKey'));"));
        } finally {
            resourceKey.install(ResourceFixtures.KEY);
        }
    }

    @Test
    public void test_an_unreadable_definition_is_reported_never_treated_as_absent() throws Exception {
        IocContainer.get(FileSystem.class).metadataFiles().writeResource(PROJECT, "brokenOne", "{not json");
        IocContainer.get(ResourceCache.class).remove(PROJECT, "brokenOne");

        assertEquals("resources: resource 'brokenOne' cannot be read|resources: resource 'brokenOne' cannot be read",
                text("""
                        import resources from 'resources';
                        const messages = [];
                        for (const call of [() => resources.get('brokenOne'), () => resources.names()]) {
                            try { call(); } catch (e) { messages.push(e.message); }
                        }
                        return messages.join('|');
                        """));
    }

    @Test
    public void test_a_service_is_not_available_while_services_are_disabled() {
        assertInstanceOf(SaveResourceResponse.class,
                ResourceFixtures.saveService(PROJECT, "pgPool", "export async function query(sql) { return sql; }"));
        final var configuration = Configuration.getInstance();
        configuration.override(ConfigKey.SERVICES_ENABLED, "false");
        try {
            assertEquals("resources: service 'pgPool' is not available|true", text("""
                    import resources from 'resources';
                    try { resources.get('pgPool'); return 'got'; } catch (e) {
                        return e.message + '|' + resources.has('pgPool');
                    }
                    """));
        } finally {
            configuration.override(ConfigKey.SERVICES_ENABLED, ConfigKey.SERVICES_ENABLED.defaultValue());
        }
    }

    @Test
    public void test_a_service_endpoint_answers_through_a_frozen_stub_of_promises() {
        ResourceFixtures.saveService(PROJECT, "pgPool", "export async function query(sql) { return sql; }");
        final ServiceEndpoint endpoint = new ServiceEndpoint() {
            @Override
            public List<String> exports() {
                return List.of("echo", "fail", "boom");
            }

            @Override
            public CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments, long deadlineNanos) {
                return switch (function) {
                    case "echo" ->
                        CompletableFuture.supplyAsync(() -> arguments, task -> Thread.ofVirtual().start(task));
                    case "fail" ->
                        CompletableFuture.failedFuture(new ScriptCallableException("RangeError", "pool exhausted"));
                    default -> throw new IllegalStateException("service stopped");
                };
            }
        };
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = new ServiceHost(
                ProjectHostBindings.of(null, project, null, ProjectHostBindings.limitsFromConfiguration(), null),
                new EnforcingResourceAccess(PROJECT, (_, _) -> endpoint));
        final var result = SIMPLE_JS.run("""
                import resources from 'resources';
                const pool = resources.get('pgPool');
                const echoed = await pool.echo(1, 'a', { b: true });
                let failure = 'none';
                try { await pool.fail(); } catch (e) { failure = e.name + ':' + e.message; }
                let refused = 'none';
                const cyclic = {}; cyclic.self = cyclic;
                try { await pool.echo(cyclic); } catch (e) { refused = e.name; }
                let stopped = 'none';
                try { await pool.boom(); } catch (e) { stopped = e.message; }
                return [JSON.stringify(echoed), failure, refused, stopped, Object.isFrozen(pool), typeof pool.query]
                    .join('|');
                """, host);

        assertEquals("[1,\"a\",{\"b\":true}]|RangeError:pool exhausted|TypeError|service stopped|true|undefined",
                result.getValue().asJsonString().getValue(), result.getErrorMessage());
    }

    @Test
    public void test_a_service_call_at_the_depth_limit_is_refused_before_it_reaches_the_service() {
        ResourceFixtures.saveService(PROJECT, "pgPool", "export async function query(sql) { return sql; }");
        final var reached = new AtomicInteger();
        final ServiceEndpoint endpoint = new ServiceEndpoint() {
            @Override
            public List<String> exports() {
                return List.of("echo");
            }

            @Override
            public CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments, long deadlineNanos) {
                reached.incrementAndGet();
                return CompletableFuture.completedFuture(arguments);
            }
        };
        final var project = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var host = new ServiceHost(ProjectHostBindings.of(null, project, null, ResourceLimits.unlimited(), null),
                new EnforcingResourceAccess(PROJECT, (_, _) -> endpoint));
        final var result = SIMPLE_JS.run("""
                import resources from 'resources';
                const pool = resources.get('pgPool');
                function nest(n) {
                    if (n === 0) {
                        try { pool.echo(1); return 'ran'; } catch (e) { return e.name + ': ' + e.message; }
                    }
                    return [0].map(() => nest(n - 1))[0];
                }
                const deep = nest(%d);
                const shallow = await pool.echo(2);
                return deep + '|' + JSON.stringify(shallow);
                """.formatted((NativeDepth.MAX - NativeDepth.DB_CALL_RESERVE) / 2), host);

        assertFalse(result.isError(), result::getErrorMessage);
        assertEquals("RangeError: " + NativeDepth.EXCEEDED + "|[2]", result.getValue().asJsonString().getValue());
        assertEquals(1, reached.get(), "only the call with headroom reached the service");
    }

    private record ServiceHost(HostBindings delegate, ResourceAccess resources) implements HostBindings {
        @Override
        public JsonObject args() {
            return delegate.args();
        }

        @Override
        public ProjectAccess project() {
            return delegate.project();
        }

        @Override
        public Consumer<String> console() {
            return delegate.console();
        }

        @Override
        public ResourceLimits limits() {
            return delegate.limits();
        }
    }

    @Test
    public void test_the_access_reads_the_definition_on_every_call() {
        final var access = new EnforcingResourceAccess(PROJECT);
        final var before = assertInstanceOf(ResourceValue.Config.class, access.get("flags"));
        save(PROJECT, "flags", "CONFIG", "{\"beta\":false}");
        final var after = assertInstanceOf(ResourceValue.Config.class, access.get("flags"));

        assertTrue(before.value().asJsonObject().get("beta").asJsonBoolean().getValue());
        assertFalse(after.value().asJsonObject().get("beta").asJsonBoolean().getValue());
        assertNull(access.get("oldFlags"));
        assertNull(access.get("Flags"));
        assertEquals("false", text("import resources from 'resources'; return String(resources.get('flags').beta);"));
    }

    @Test
    public void test_triggers_and_pipeline_scripts_resolve_the_import_but_every_call_throws() {
        final var source = """
                import resources from 'resources';
                const messages = [];
                for (const call of [() => resources.get('flags'), () => resources.has('flags'), () => resources.names()]) {
                    try { call(); } catch (e) { messages.push(e.message); }
                }
                return messages.join('|');
                """;
        final var expected = String.join("|", "resources is not available here", "resources is not available here",
                "resources is not available here");
        final var trigger = SIMPLE_JS.run(source,
                BeforeTriggerHostBindings.live(PROJECT, BeforeTriggerHostBindings.limitsFromConfiguration(), null));
        final var pipeline = SIMPLE_JS.run(source,
                PipelineHostBindings.of(PipelineHostBindings.limitsFromConfiguration()));

        assertEquals(expected, trigger.getValue().asJsonString().getValue(), trigger.getErrorMessage());
        assertEquals(expected, pipeline.getValue().asJsonString().getValue(), pipeline.getErrorMessage());
        try (var callable = SIMPLE_JS.openCallable(
                "import resources from 'resources'; export default (doc) => { try { return resources.has(doc.n); }"
                        + " catch (e) { return e.message; } };",
                PipelineHostBindings.of(PipelineHostBindings.limitsFromConfiguration()))) {
            final var document = new JsonObject();
            document.add("n", new JsonString("flags"));
            assertEquals("resources is not available here",
                    callable.apply(document, Set.of()).asJsonString().getValue());
        }
    }

    @Test
    public void test_a_shared_module_resolves_names_against_the_importing_project() {
        SharedModuleFixtures.save(everywhere("flagReader",
                "import resources from 'resources'; export const beta = () => resources.get('flags').beta;"));
        final var script = "import { beta } from 'shared/flagReader';"
                + " try { return String(beta()); } catch (e) { return e.message; }";

        assertEquals("true", text(script));
        assertEquals("resources: no resource 'flags'", runIn(OTHER, script).getValue().asJsonString().getValue());
    }

    @Test
    public void test_an_unscoped_run_has_no_resources() {
        final var access = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, null);
        final var result = SIMPLE_JS.run(
                "import resources from 'resources'; try { resources.names(); } catch (e) { return e.message; }",
                ProjectHostBindings.of(null, access, null, ProjectHostBindings.limitsFromConfiguration(), null));
        assertEquals("resources is not available here", result.getValue().asJsonString().getValue());
    }
}
