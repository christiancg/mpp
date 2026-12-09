package org.ccg.mpp.test;

import java.io.IOException;
import java.util.List;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.SharedModuleOperationHelper;
import org.ccg.mpp.ops.req.SaveSharedModuleRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class SharedModuleFixtures {
    public static final String ADMIN = "sharedadmin";

    private SharedModuleFixtures() {
    }

    public static void clear() throws IOException {
        final var fs = IocContainer.get(FileSystem.class);
        final var cache = IocContainer.get(SharedModuleCache.class);
        final var compiled = IocContainer.get(CompiledProcedureCache.class);
        for (final var name : fs.metadataFiles().listSharedModuleNames()) {
            fs.metadataFiles().deleteSharedModule(name);
            cache.remove(name);
            compiled.invalidateShared(name);
        }
        Configuration.getInstance().override(ConfigKey.MAX_SHARED_MODULES, ConfigKey.MAX_SHARED_MODULES.defaultValue());
    }

    public static SaveSharedModuleRequest sharedWith(String name, String source, String... projects) {
        final var request = new SaveSharedModuleRequest(name, source);
        request.setProjects(List.of(projects));
        return request;
    }

    public static SaveSharedModuleRequest everywhere(String name, String source) {
        final var request = new SaveSharedModuleRequest(name, source);
        request.setAllProjects(true);
        return request;
    }

    public static OperationResponse save(SaveSharedModuleRequest request) {
        return SharedModuleOperationHelper.process(request, ADMIN);
    }

    public static SharedModuleDefinition stored(String name) {
        return IocContainer.get(SharedModuleCache.class).get(name);
    }
}
