package org.ccg.mpp.simplejs.host;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.ops.resource.ConfigKind;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SecretKind;
import org.ccg.mpp.ops.resource.SecretSealer;
import org.ccg.mpp.ops.resource.SecretUnsealException;
import org.ccg.mpp.ops.resource.ServiceKind;

public final class EnforcingResourceAccess implements ResourceAccess {
    private static final Logger logger = Logger.logFor(EnforcingResourceAccess.class);
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String WRAPPED_VALUE = "v";

    private final String projectName;
    private final ServiceEndpoints services;

    public EnforcingResourceAccess(String projectName) {
        this(projectName, ServiceEndpoints.NONE);
    }

    public EnforcingResourceAccess(String projectName, ServiceEndpoints services) {
        this.projectName = projectName;
        this.services = services == null ? ServiceEndpoints.NONE : services;
    }

    public String projectName() {
        return projectName;
    }

    @Override
    public ResourceValue get(String name) {
        final var definition = served(name);
        if (definition == null) {
            return null;
        }
        return switch (definition.getKind()) {
            case ResourceDefinition.CONFIG -> new ResourceValue.Config(definition.bodyValue(ConfigKind.VALUE_FIELD));
            case ResourceDefinition.SECRET -> new ResourceValue.Secret(unsealed(definition));
            default -> new ResourceValue.Service(services.open(projectName, name));
        };
    }

    @Override
    public String serviceSource(String name) {
        final var definition = served(name);
        return definition == null || !ResourceDefinition.SERVICE.equals(definition.getKind())
                ? null
                : definition.bodyString(ServiceKind.SOURCE_FIELD);
    }

    @Override
    public boolean has(String name) {
        return served(name) != null;
    }

    @Override
    public List<String> names() {
        final List<String> stored;
        try {
            stored = resources.names(projectName);
        } catch (IOException | MetadataReadException unreadable) {
            logger.warning("The resources of project '" + projectName + "' cannot be listed for a script: "
                    + unreadable.getMessage());
            throw new ResourceAccessException("resources: the project's resources cannot be listed");
        }
        final var result = new ArrayList<String>();
        for (final var name : stored) {
            if (served(name) != null) {
                result.add(name);
            }
        }
        Collections.sort(result);
        return result;
    }

    private ResourceDefinition served(String name) {
        if (!NameValidations.isValidProcedureName(name)) {
            return null;
        }
        final ResourceDefinition definition;
        try {
            definition = resources.get(projectName, name);
        } catch (MetadataReadException unreadable) {
            logger.warning("The resource '" + name + "' of project '" + projectName + "' cannot be read for a script: "
                    + unreadable.getMessage());
            throw new ResourceAccessException("resources: resource '" + name + "' cannot be read");
        }
        return definition != null && definition.isEnabled() && name.equals(definition.getName()) ? definition : null;
    }

    private JsonBaseElement unsealed(ResourceDefinition definition) {
        final var name = definition.getName();
        final var sealed = definition.bodyValue(SecretKind.SEALED_FIELD);
        try {
            final var text = SecretSealer.unseal(resourceKey.current(), projectName, name,
                    sealed != null && sealed.isJsonObject() ? sealed.asJsonObject() : null);
            return eJson.fromJson("{\"" + WRAPPED_VALUE + "\":" + text + "}", JsonObject.class).get(WRAPPED_VALUE);
        } catch (SecretUnsealException | RuntimeException failure) {
            logger.warning("The secret '" + name + "' of project '" + projectName + "' cannot be unsealed ("
                    + failure.getMessage() + ")");
            throw new ResourceAccessException("resources: secret '" + name + "' cannot be unsealed");
        }
    }
}
