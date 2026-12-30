package org.ccg.mpp.unit.ops.resource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.req.ListResourcesRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resource.ServiceLifecycle;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.ops.resp.ListResourcesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;

final class ResourceFixture {
    static final String PROJECT = TestGlobals.PROJECT;
    static final String DEFINER = "res_alice";
    static final String OTHER = "res_bob";
    static final String READER = "res_carol";
    static final String ROOT = "res_root";
    static final SealingKey KEY = SealingKey.generate();
    static final RecordingServices SERVICES = new RecordingServices();
    private static final EJson eJson = new EJson();
    private static final Configuration configuration = Configuration.getInstance();
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private static final ServiceLifecycleHolder serviceHooks = IocContainer.get(ServiceLifecycleHolder.class);
    private static SealingKey previousKey;

    private ResourceFixture() {
    }

    static final class RecordingServices implements ServiceLifecycle {
        private final List<String> retired = new ArrayList<>();

        @Override
        public synchronized void retire(String projectName, String name) {
            retired.add(projectName + "|" + name);
        }

        @Override
        public void retireProject(String projectName) {
        }

        @Override
        public JsonObject instanceOf(String projectName, String name) {
            return eJson.fromJson("{\"state\":\"RUNNING\",\"pendingCalls\":2}", JsonObject.class);
        }

        synchronized List<String> retired() {
            return List.copyOf(retired);
        }

        synchronized void clear() {
            retired.clear();
        }
    }

    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveUserEntry(user(DEFINER, ScriptPermissionLevel.MANAGE));
        AdminOperationHelper.saveUserEntry(user(OTHER, ScriptPermissionLevel.MANAGE));
        AdminOperationHelper.saveUserEntry(user(READER, ScriptPermissionLevel.RUN));
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry(ROOT, "h", true, Set.of(), new HashMap<>(), new HashMap<>()));
        previousKey = resourceKey.current();
        resourceKey.install(KEY);
        serviceHooks.install(SERVICES);
    }

    static void tearDown() throws Exception {
        resourceKey.install(previousKey);
        serviceHooks.reset();
        configuration.override(ConfigKey.MAX_RESOURCES_PER_PROJECT, ConfigKey.MAX_RESOURCES_PER_PROJECT.defaultValue());
        configuration.override(ConfigKey.RESOURCE_MAX_VALUE_BYTES, ConfigKey.RESOURCE_MAX_VALUE_BYTES.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    static void reset() throws Exception {
        for (final var name : fs.metadataFiles().listResourceNames(PROJECT)) {
            fs.metadataFiles().deleteResource(PROJECT, name);
            resources.remove(PROJECT, name);
        }
        resourceKey.install(KEY);
        SERVICES.clear();
        configuration.override(ConfigKey.MAX_RESOURCES_PER_PROJECT, ConfigKey.MAX_RESOURCES_PER_PROJECT.defaultValue());
        configuration.override(ConfigKey.RESOURCE_MAX_VALUE_BYTES, ConfigKey.RESOURCE_MAX_VALUE_BYTES.defaultValue());
    }

    static AdminUserEntry user(String name, ScriptPermissionLevel level) {
        return new AdminUserEntry(name, "h", false, Set.of(), new HashMap<>(Map.of(PROJECT, PermissionLevel.READ)),
                new HashMap<>(), new HashMap<>(Map.of(PROJECT, level)));
    }

    static JsonBaseElement json(String text) {
        return eJson.fromJson("{\"v\":" + text + "}", JsonObject.class).get("v");
    }

    static SaveResourceRequest valued(String name, String kind, String valueJson) {
        final var request = new SaveResourceRequest(PROJECT, name, kind);
        if (valueJson != null) {
            request.setValue(json(valueJson));
        }
        return request;
    }

    static SaveResourceRequest service(String name, String source) {
        final var request = new SaveResourceRequest(PROJECT, name, "SERVICE");
        request.setSource(source);
        return request;
    }

    static OperationResponse save(SaveResourceRequest request, String actingUser) {
        return ResourceOperationHelper.process(request, actingUser);
    }

    static List<JsonObject> list(boolean includeValues) {
        final var request = new ListResourcesRequest(PROJECT);
        request.setIncludeValues(includeValues);
        return ((ListResourcesResponse) ResourceOperationHelper.process(request, ROOT)).getResources();
    }

    static JsonObject listed(String name, boolean includeValues) {
        return list(includeValues).stream().filter(json -> name.equals(json.get("name").asJsonString().getValue()))
                .findFirst().orElseThrow();
    }

    static String rawFile(String name) throws Exception {
        return fs.metadataFiles().readResource(PROJECT, name);
    }
}
