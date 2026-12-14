package org.ccg.mpp.test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Set;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class ResourceFixtures {
    public static final String ADMIN = "resource_admin";
    public static final SealingKey KEY = SealingKey.generate();
    private static final EJson eJson = new EJson();
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private static SealingKey previousKey;

    private ResourceFixtures() {
    }

    public static void installKey() throws Exception {
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry(ADMIN, "h", true, Set.of(), new HashMap<>(), new HashMap<>()));
        previousKey = resourceKey.current();
        resourceKey.install(KEY);
    }

    public static void restoreKey() {
        resourceKey.install(previousKey);
    }

    public static void clear(String projectName) throws IOException {
        final var fs = IocContainer.get(FileSystem.class);
        final var resources = IocContainer.get(ResourceCache.class);
        for (final var name : fs.metadataFiles().listResourceNames(projectName)) {
            fs.metadataFiles().deleteResource(projectName, name);
            resources.remove(projectName, name);
        }
        resourceKey.install(KEY);
    }

    public static OperationResponse save(String projectName, String name, String kind, String valueJson) {
        return save(projectName, name, kind, valueJson, true);
    }

    public static OperationResponse save(String projectName, String name, String kind, String valueJson,
            boolean enabled) {
        final var request = new SaveResourceRequest(projectName, name, kind);
        request.setValue(eJson.fromJson("{\"v\":" + valueJson + "}", JsonObject.class).get("v"));
        request.setEnabled(enabled);
        return ResourceOperationHelper.process(request, ADMIN);
    }

    public static OperationResponse saveService(String projectName, String name, String source) {
        final var request = new SaveResourceRequest(projectName, name, "service");
        request.setSource(source);
        return ResourceOperationHelper.process(request, ADMIN);
    }
}
