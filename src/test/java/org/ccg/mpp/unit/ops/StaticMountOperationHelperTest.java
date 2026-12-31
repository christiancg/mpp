package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.StaticMountOperationHelper;
import org.ccg.mpp.ops.req.DeleteStaticMountRequest;
import org.ccg.mpp.ops.req.ListStaticMountsRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveStaticMountRequest;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.ListStaticMountsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveStaticMountResponse;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class StaticMountOperationHelperTest {
    private static final String DEFINER = "sm_alice";
    private static final String OTHER = "sm_bob";
    private static final String ROOT = "sm_root";
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final MountTable mountTable = IocContainer.get(MountTable.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveUserEntry(user(DEFINER, false));
        AdminOperationHelper.saveUserEntry(user(OTHER, false));
        AdminOperationHelper.saveUserEntry(user(ROOT, true));
    }

    @AfterAll
    static void tearDown() throws Exception {
        configuration.override(ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT,
                ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT.defaultValue());
        IocContainer.get(MountTable.class).forgetProject(PROJECT);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static AdminUserEntry user(String name, boolean admin) {
        return new AdminUserEntry(name, "h", admin, Set.of(), new HashMap<>(), new HashMap<>());
    }

    @BeforeEach
    void reset() throws Exception {
        for (final var name : fs.metadataFiles().listStaticMountNames(PROJECT)) {
            fs.metadataFiles().deleteStaticMount(PROJECT, name);
            cache.removeStaticMount(PROJECT, name);
        }
        mountTable.reload(PROJECT);
        configuration.override(ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT,
                ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT.defaultValue());
    }

    private static SaveStaticMountRequest request(String name, String prefix) {
        return new SaveStaticMountRequest(PROJECT, name, prefix, "/public");
    }

    private static OperationResponse save(SaveStaticMountRequest request, String actingUser) {
        return StaticMountOperationHelper.process(request, actingUser);
    }

    private static OperationResponse list() {
        return StaticMountOperationHelper.process(new ListStaticMountsRequest(PROJECT), ROOT);
    }

    @Test
    public void test_save_stores_defaults_and_list_shows_the_url() {
        final var saved = assertInstanceOf(SaveStaticMountResponse.class, save(request("site", "/shop/"), DEFINER));
        assertEquals(1, saved.getVersion());
        final var listed = assertInstanceOf(ListStaticMountsResponse.class, list()).getStaticMounts();
        assertEquals(1, listed.size());
        final var mount = listed.getFirst();
        assertEquals("/shop", mount.get("pathPrefix").asJsonString().getValue());
        assertEquals("index.html", mount.get("indexFile").asJsonString().getValue());
        assertEquals("no-cache", mount.get("cacheControl").asJsonString().getValue());
        assertEquals("/" + PROJECT + "/shop", mount.get("url").asJsonString().getValue());
        assertEquals(DEFINER, mount.get("definer").asJsonString().getValue());
        final var matched = mountTable.match(PROJECT, List.of("shop", "a.css"));
        assertEquals("site", matched.mount().getName());
        assertEquals(List.of("a.css"), matched.remainder());
    }

    @Test
    public void test_an_empty_index_file_disables_it_and_optional_fields_are_kept() {
        final var request = request("downloads", "/");
        request.setIndexFile("");
        request.setFallbackFile("app.html");
        request.setCacheControl("max-age=3600");
        request.setServeHidden(true);
        request.setDescription("files");
        request.setEnabled(false);
        assertInstanceOf(SaveStaticMountResponse.class, save(request, DEFINER));
        final var stored = cache.getStaticMount(PROJECT, "downloads");
        assertNull(stored.getServing().indexFile());
        assertEquals("app.html", stored.getServing().fallbackFile());
        assertEquals("max-age=3600", stored.getServing().cacheControl());
        assertTrue(stored.getServing().serveHidden());
        assertEquals("files", stored.getDescription());
        assertNull(mountTable.match(PROJECT, List.of()));
    }

    @Test
    public void test_update_with_if_version_and_a_conflict() {
        save(request("site", "/"), DEFINER);
        final var update = request("site", "/v2");
        update.setIfVersion(1L);
        assertEquals(2, assertInstanceOf(SaveStaticMountResponse.class, save(update, DEFINER)).getVersion());
        final var stale = request("site", "/v3");
        stale.setIfVersion(1L);
        assertEquals(ErrorCode.DEFINITION_VERSION_CONFLICT.getCode(), save(stale, DEFINER).getErrorCode());
    }

    @Test
    public void test_a_taken_prefix_is_refused() {
        save(request("one", "/docs"), DEFINER);
        assertEquals(ErrorCode.STATIC_MOUNT_PREFIX_CONFLICT.getCode(),
                save(request("two", "/docs/"), DEFINER).getErrorCode());
        assertInstanceOf(SaveStaticMountResponse.class, save(request("one", "/docs"), DEFINER));
    }

    @Test
    public void test_the_cap_is_enforced() {
        configuration.override(ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT, "1");
        save(request("one", "/a"), DEFINER);
        assertEquals(ErrorCode.TOO_MANY_STATIC_MOUNTS.getCode(), save(request("two", "/b"), DEFINER).getErrorCode());
    }

    @Test
    public void test_a_foreign_definer_is_refused_and_an_admin_is_exempt() {
        save(request("site", "/"), DEFINER);
        assertEquals(ErrorCode.DEFINITION_OWNED_BY_OTHER_DEFINER.getCode(),
                save(request("site", "/x"), OTHER).getErrorCode());
        assertEquals(ErrorCode.DEFINITION_OWNED_BY_OTHER_DEFINER.getCode(), StaticMountOperationHelper
                .process(new DeleteStaticMountRequest(PROJECT, "site"), OTHER).getErrorCode());
        assertInstanceOf(SaveStaticMountResponse.class, save(request("site", "/y"), ROOT));
    }

    @Test
    public void test_delete_removes_it_and_is_idempotent() {
        save(request("site", "/"), DEFINER);
        assertEquals(OperationStatus.OK,
                StaticMountOperationHelper.process(new DeleteStaticMountRequest(PROJECT, "site"), DEFINER).getStatus());
        assertEquals(OperationStatus.OK,
                StaticMountOperationHelper.process(new DeleteStaticMountRequest(PROJECT, "site"), DEFINER).getStatus());
        assertTrue(assertInstanceOf(ListStaticMountsResponse.class, list()).getStaticMounts().isEmpty());
        assertNull(mountTable.match(PROJECT, List.of("x")));
    }

    @Test
    public void test_an_unknown_project_is_refused_everywhere() {
        final var missing = "no_such_project";
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                save(new SaveStaticMountRequest(missing, "site", "/", "/public"), ROOT).getErrorCode());
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                StaticMountOperationHelper.process(new DeleteStaticMountRequest(missing, "site"), ROOT).getErrorCode());
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                StaticMountOperationHelper.process(new ListStaticMountsRequest(missing), ROOT).getErrorCode());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", value = {"docs|/public|null|null|null",
            "/{id}|/public|null|null|null", "/|/a*b|null|null|null", "/|/public|/|null|null", "/|/public|null|..|null",
            "/|/public|null|null|''", "/|/public|null|null|bad\u0001header"})
    public void test_invalid_definitions_are_400_53(String prefix, String folder, String indexFile, String fallbackFile,
            String cacheControl) {
        final var request = new SaveStaticMountRequest(PROJECT, "site", prefix, folder);
        request.setIndexFile(indexFile);
        request.setFallbackFile(fallbackFile);
        request.setCacheControl("''".equals(cacheControl) ? "" : cacheControl);
        final var validation = RequestValidator.validate(request);
        assertEquals(ErrorCode.INVALID_STATIC_MOUNT, validation.getErrorCode(), validation.getErrorMessage());
    }

    @Test
    public void test_the_validator_checks_names_and_the_helper_refuses_a_bad_prefix_too() {
        final OperationRequest badName = new SaveStaticMountRequest(PROJECT, "bad name", "/", "/public");
        assertEquals(ErrorCode.VALIDATION_ERROR, RequestValidator.validate(badName).getErrorCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                RequestValidator.validate(new DeleteStaticMountRequest(PROJECT, "bad name")).getErrorCode());
        assertTrue(RequestValidator.validate(new ListStaticMountsRequest(PROJECT)).isValid());
        assertEquals(ErrorCode.INVALID_STATIC_MOUNT.getCode(), save(request("site", "nope"), ROOT).getErrorCode());
    }
}
