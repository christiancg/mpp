package org.ccg.mpp.unit.ops.resource;

import static org.ccg.mpp.unit.ops.resource.ResourceFixture.DEFINER;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.PROJECT;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.READER;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.ROOT;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.json;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.list;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.listed;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.rawFile;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.save;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.valued;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.ListResourcesRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resp.ListResourcesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ResourceOperationHelperTest {
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final ResourceCache resources = IocContainer.get(ResourceCache.class);

    @BeforeAll
    static void setUp() throws Exception {
        ResourceFixture.setUp();
    }

    @AfterAll
    static void tearDown() throws Exception {
        ResourceFixture.tearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        ResourceFixture.reset();
    }

    private static void assertRefused(ErrorCode code, OperationResponse response) {
        assertEquals(code.getCode(), response.getErrorCode(), response.getMessage());
    }

    private static long versionOf(OperationResponse response) {
        return assertInstanceOf(SaveResourceResponse.class, response, response.getMessage()).getVersion();
    }

    @Test
    public void test_a_config_is_saved_updated_and_listed_with_its_value_only_on_request() {
        final var request = valued("flags", "config", "{\"beta\":true}");
        request.setDescription("feature flags");
        assertEquals(1, versionOf(save(request, DEFINER)));
        assertEquals(2, versionOf(save(valued("flags", "config", "{\"beta\":false}"), DEFINER)));

        final var summary = listed("flags", false);
        assertEquals("config", summary.get("kind").asJsonString().getValue());
        assertEquals(2, summary.get("version").asJsonNumber().getValue().longValue());
        assertEquals(DEFINER, summary.get("updatedBy").asJsonString().getValue());
        assertTrue(summary.get("disabledReason").isJsonNull());
        assertFalse(summary.has("value"));
        assertEquals(json("{\"beta\":false}"), listed("flags", true).get("value"));
    }

    @Test
    public void test_a_stale_if_version_is_a_conflict() {
        save(valued("flags", "config", "1"), DEFINER);
        final var request = valued("flags", "config", "2");
        request.setIfVersion(5L);

        assertRefused(ErrorCode.DEFINITION_VERSION_CONFLICT, save(request, DEFINER));
    }

    @Test
    public void test_a_resource_never_changes_kind() {
        save(valued("flags", "config", "1"), DEFINER);

        final var refused = save(valued("flags", "secret", "\"s3cret-value\""), DEFINER);

        assertRefused(ErrorCode.INVALID_RESOURCE, refused);
        assertTrue(refused.getMessage().contains("delete it first"), refused.getMessage());
    }

    @Test
    public void test_the_project_cap_refuses_one_more_but_not_a_replacement() {
        configuration.override(ConfigKey.MAX_RESOURCES_PER_PROJECT, "1");
        save(valued("one", "config", "1"), DEFINER);

        assertRefused(ErrorCode.TOO_MANY_RESOURCES, save(valued("two", "config", "2"), DEFINER));
        assertEquals(2, versionOf(save(valued("one", "config", "3"), DEFINER)));
    }

    @Test
    public void test_values_are_bounded_and_typed_by_kind() {
        configuration.override(ConfigKey.RESOURCE_MAX_VALUE_BYTES, "16");
        assertRefused(ErrorCode.INVALID_RESOURCE, save(valued("big", "config", "\"0123456789abcdef\""), DEFINER));
        assertRefused(ErrorCode.INVALID_RESOURCE, save(valued("none", "config", null), DEFINER));
        final var withOptions = valued("opts", "config", "1");
        withOptions.setOptions(json("{\"idleTimeoutMs\":5}").asJsonObject());
        assertRefused(ErrorCode.INVALID_RESOURCE, save(withOptions, DEFINER));
        final var withSource = valued("src", "secret", "\"abc\"");
        withSource.setSource("export const a = 1;");
        assertRefused(ErrorCode.INVALID_RESOURCE, save(withSource, DEFINER));
        assertRefused(ErrorCode.INVALID_RESOURCE, save(valued("odd", "ratelimiter", "1"), DEFINER));
        assertTrue(list(true).isEmpty());
    }

    @Test
    public void test_a_secret_is_stored_sealed_and_never_listed() throws Exception {
        assertRefused(ErrorCode.INVALID_RESOURCE, save(valued("stripeKey", "secret", null), DEFINER));
        save(valued("stripeKey", "secret", "\"sk_live_0123456789\""), DEFINER);

        final var raw = rawFile("stripeKey");
        assertFalse(raw.contains("sk_live"), raw);
        assertTrue(raw.contains(ResourceFixture.KEY.keyId()), raw);
        for (final var includeValues : List.of(false, true)) {
            final var listedSecret = listed("stripeKey", includeValues);
            assertTrue(listedSecret.get("hasValue").asJsonBoolean().getValue());
            assertFalse(listedSecret.has("value"));
            assertFalse(listedSecret.toString().contains("sealed"));
        }
    }

    @Test
    public void test_a_secret_update_without_a_value_keeps_the_sealed_body() {
        save(valued("stripeKey", "secret", "{\"user\":\"u\",\"password\":\"p4ssw0rd\"}"), DEFINER);
        final var sealed = listed("stripeKey", false);
        final var before = resources.get(PROJECT, "stripeKey").bodyValue("sealed");
        final var update = valued("stripeKey", "secret", null);
        update.setDescription("rotated description");

        assertEquals(2, versionOf(save(update, DEFINER)));

        final var after = resources.get(PROJECT, "stripeKey");
        assertEquals(before, after.bodyValue("sealed"));
        assertEquals("rotated description", after.getDescription());
        assertEquals(sealed.get("createdAt"), listed("stripeKey", false).get("createdAt"));
    }

    @Test
    public void test_a_secret_cannot_be_saved_without_a_loaded_key() {
        IocContainer.get(ResourceKey.class).clear();

        final var refused = save(valued("stripeKey", "secret", "\"abc\""), DEFINER);

        assertRefused(ErrorCode.ERROR_SAVING_RESOURCE, refused);
        assertTrue(refused.getMessage().contains("resourceKeyPath"), refused.getMessage());
    }

    @Test
    public void test_delete_removes_and_an_unknown_name_is_not_found() throws Exception {
        save(valued("flags", "config", "1"), DEFINER);

        final var deleted = ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "flags"), DEFINER);

        assertEquals(OperationStatus.OK, deleted.getStatus());
        assertNull(rawFile("flags"));
        assertRefused(ErrorCode.RESOURCE_NOT_FOUND,
                ResourceOperationHelper.process(new DeleteResourceRequest(PROJECT, "flags"), DEFINER));
    }

    @Test
    public void test_an_unknown_project_is_not_found() {
        final var request = new SaveResourceRequest("noSuchProject", "flags", "config");
        request.setValue(json("1"));

        assertRefused(ErrorCode.PROJECT_NOT_FOUND, save(request, DEFINER));
        assertRefused(ErrorCode.PROJECT_NOT_FOUND,
                ResourceOperationHelper.process(new DeleteResourceRequest("noSuchProject", "flags"), DEFINER));
        assertRefused(ErrorCode.PROJECT_NOT_FOUND,
                ResourceOperationHelper.process(new ListResourcesRequest("noSuchProject"), DEFINER));
    }

    @Test
    public void test_names_narrow_the_listing() {
        save(valued("one", "config", "1"), DEFINER);
        save(valued("two", "config", "2"), DEFINER);
        final var request = new ListResourcesRequest(PROJECT);
        request.setNames(List.of("two", "missing"));

        final var listedNames = ((ListResourcesResponse) ResourceOperationHelper.process(request, ROOT)).getResources()
                .stream().map(json -> json.get("name").asJsonString().getValue()).toList();

        assertEquals(List.of("two"), listedNames);
    }

    @Test
    public void test_include_values_needs_script_manage() {
        final var request = new ListResourcesRequest(PROJECT);
        request.setIncludeValues(true);

        final var reader = cache.getAdminUserEntry(READER);
        final var denied = AuthorizationChecker.check(request, reader);
        assertFalse(denied.isAllowed());
        assertEquals(ErrorCode.SOURCE_REQUIRES_MANAGE, denied.getErrorCode());
        assertTrue(AuthorizationChecker.check(request, cache.getAdminUserEntry(DEFINER)).isAllowed());
        request.setIncludeValues(false);
        assertTrue(AuthorizationChecker.check(request, reader).isAllowed());
    }

    @Test
    public void test_any_secret_stored_sees_secrets_only() {
        save(valued("flags", "config", "\"secret\""), DEFINER);
        assertFalse(ResourceOperationHelper.anySecretStored());

        save(valued("stripeKey", "secret", "\"abc\""), DEFINER);
        assertTrue(ResourceOperationHelper.anySecretStored());
    }
}
