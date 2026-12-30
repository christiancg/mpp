package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ServiceInstances;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

abstract class ServiceInstancesFixture {
    static final String PROJECT = TestGlobals.PROJECT;
    static final long WAIT_SECONDS = 20;
    private static final EJson eJson = new EJson();
    private static final Configuration configuration = Configuration.getInstance();
    private static final ServiceLifecycleHolder hooks = IocContainer.get(ServiceLifecycleHolder.class);

    private final List<ConfigKey> overridden = new ArrayList<>();
    private final ServiceInstances instances = IocContainer.get(ServiceInstances.class);

    @BeforeAll
    static void setUpProject() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        ResourceFixtures.installKey();
    }

    @AfterAll
    static void tearDownProject() throws Exception {
        ResourceFixtures.clear(PROJECT);
        ResourceFixtures.restoreKey();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void installInstances() throws Exception {
        ResourceFixtures.clear(PROJECT);
        hooks.install(instances);
    }

    @AfterEach
    void stopInstances() {
        instances.stopAll(WAIT_SECONDS * 1_000L);
        instances.resume();
        hooks.reset();
        for (final var key : overridden) {
            configuration.override(key, key.defaultValue());
        }
        overridden.clear();
    }

    ServiceInstances instances() {
        return instances;
    }

    void override(ConfigKey key, String value) {
        overridden.add(key);
        configuration.override(key, value);
    }

    static void save(String name, String source) {
        save(name, source, null);
    }

    static void save(String name, String source, String optionsJson) {
        save(name, source, optionsJson, ResourceFixtures.ADMIN);
    }

    static void save(String name, String source, String optionsJson, String definer) {
        final var request = new SaveResourceRequest(PROJECT, name, "SERVICE");
        request.setSource(source);
        if (optionsJson != null) {
            request.setOptions(eJson.fromJson(optionsJson, JsonObject.class));
        }
        final var response = ResourceOperationHelper.process(request, definer);
        assertInstanceOf(SaveResourceResponse.class, response, response.getMessage());
    }

    CompletableFuture<JsonBaseElement> call(String name, String function, Object... arguments) {
        return instances.call(PROJECT, name, function, array(arguments), -1);
    }

    JsonBaseElement answer(String name, String function, Object... arguments) throws Exception {
        return call(name, function, arguments).get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static ScriptCallableException failureOf(CompletableFuture<JsonBaseElement> call) {
        final var thrown = assertThrows(ExecutionException.class, () -> call.get(WAIT_SECONDS, TimeUnit.SECONDS));
        return assertInstanceOf(ScriptCallableException.class, thrown.getCause());
    }

    String echoPoolState() {
        return instances.instanceOf(PROJECT, "echoPool").get("state").asJsonString().getValue();
    }

    @SuppressWarnings("BusyWait")
    static void await(BooleanSupplier condition, String what) throws InterruptedException {
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, what);
            Thread.sleep(10);
        }
    }

    static JsonArray array(Object... values) {
        final var array = new JsonArray();
        for (final var value : values) {
            array.add(value instanceof Number number
                    ? new JsonNumber(number.doubleValue())
                    : new JsonString(String.valueOf(value)));
        }
        return array;
    }
}
