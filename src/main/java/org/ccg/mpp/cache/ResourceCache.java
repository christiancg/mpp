package org.ccg.mpp.cache;

import java.io.IOException;
import java.util.List;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;

public class ResourceCache {
    private static final String MISS_PREFIX = "r" + Globals.COLL_IDENTIFIER_SEPARATOR;
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final Configuration configuration = Configuration.getInstance();
    private final PartitionedMissCache misses = new PartitionedMissCache(configuration.getMetadataCacheMaxEntries());
    private final NamedDefinitions<ResourceDefinition> definitions = new NamedDefinitions<>(
            configuration.getMetadataCacheMaxBytes() / 3, () -> misses,
            new NamedDefinitions.Shape<>("resource", MISS_PREFIX,
                    (projectName, name) -> fs.metadataFiles().readResource(projectName, name),
                    ResourceDefinition::fromJsonObject, ResourceDefinition::toJsonObject));

    public ResourceDefinition get(String projectName, String name) {
        return definitions.get(projectName, name);
    }

    public void put(String projectName, ResourceDefinition definition) {
        definitions.put(projectName, definition);
    }

    public void remove(String projectName, String name) {
        definitions.remove(projectName, name);
    }

    public void removeForProject(String projectName) {
        definitions.removeForProject(projectName);
    }

    public List<String> names(String projectName) throws IOException {
        return fs.metadataFiles().listResourceNames(projectName);
    }
}
