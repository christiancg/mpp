package org.ccg.mpp.cache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;

public class SharedModuleCache {
    private static final String MISS_PREFIX = "x" + Globals.COLL_IDENTIFIER_SEPARATOR;
    private static final String SCOPE = Globals.ADMIN_PROJECT_NAME;
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final Configuration configuration = Configuration.getInstance();
    private final PartitionedMissCache misses = new PartitionedMissCache(configuration.getMetadataCacheMaxEntries());
    private final NamedDefinitions<SharedModuleDefinition> definitions = new NamedDefinitions<>(
            configuration.getMetadataCacheMaxBytes() / 3, () -> misses,
            new NamedDefinitions.Shape<>("shared module", MISS_PREFIX,
                    (_, name) -> fs.metadataFiles().readSharedModule(name), SharedModuleDefinition::fromJsonObject,
                    SharedModuleDefinition::toJsonObject));

    public SharedModuleDefinition get(String name) {
        return definitions.get(SCOPE, name);
    }

    public void put(SharedModuleDefinition definition) {
        definitions.put(SCOPE, definition);
    }

    public void remove(String name) {
        definitions.remove(SCOPE, name);
    }

    public List<String> names() throws IOException {
        return fs.metadataFiles().listSharedModuleNames();
    }

    public List<SharedModuleDefinition> all() throws IOException {
        final var result = new ArrayList<SharedModuleDefinition>();
        for (final var name : names()) {
            final var definition = get(name);
            if (definition != null) {
                result.add(definition);
            }
        }
        return result;
    }
}
