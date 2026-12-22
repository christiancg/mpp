package org.ccg.mpp.unit.ops.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.GlobalPermissionType;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotaOperationHelper;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.req.CreateCollectionRequest;
import org.ccg.mpp.ops.req.CreateProjectRequest;
import org.ccg.mpp.ops.req.SetProjectQuotasRequest;
import org.ccg.mpp.ops.resp.GetProjectStatsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ProjectQuotasResponse;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProjectQuotaOperationTest {
    private static final String PROJECT = "quota_project";
    private static final String ADMIN = "quota_admin";
    private static final String CREATOR = "quota_creator";
    private static final String MANAGER = "quota_manager";

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.ensureAdminUser(ADMIN);
        saveUser(CREATOR, Set.of(GlobalPermissionType.CREATE_PROJECT), Map.of());
        saveUser(MANAGER, Set.of(), Map.of(PROJECT, PermissionLevel.READ_WRITE));
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static void saveUser(String name, Set<GlobalPermissionType> global, Map<String, PermissionLevel> projects)
            throws Exception {
        AdminOperationHelper.saveUserEntry(
                new AdminUserEntry(name, "unused", false, global, new HashMap<>(projects), new HashMap<>()));
    }

    private UUID clientOf(String username) {
        final var clientId = clientTracker.addClient(TestUtils.clientSocket());
        clientTracker.setAuthenticatedUser(clientId, username);
        return clientId;
    }

    private static JsonObject quotas(Object... pairs) {
        final var object = new JsonObject();
        for (var i = 0; i < pairs.length; i += 2) {
            final var value = pairs[i + 1];
            object.add((String) pairs[i], value == null ? JsonNull.INSTANCE : new JsonNumber((Number) value));
        }
        return object;
    }

    private OperationResponse create(String username, JsonObject quotas) {
        final var request = new CreateProjectRequest(PROJECT);
        request.setQuotas(quotas);
        return processor.processMessage(request, clientOf(username));
    }

    private static SetProjectQuotasRequest set(JsonObject quotas) {
        final var request = new SetProjectQuotasRequest(PROJECT);
        request.setQuotas(quotas);
        return request;
    }

    @Test
    public void test_create_stores_the_named_overrides_and_defaults_the_rest() {
        assertEquals(OperationStatus.OK, create(ADMIN, quotas("collections", 2, "services", 5000)).getStatus());
        assertEquals(Map.of("collections", 2L, "services", 5000L), cache.getAdminProjectEntry(PROJECT).getQuotas());
        assertEquals(2L, quotas.limitOf(PROJECT, ProjectQuota.COLLECTIONS));
        assertEquals(quotas.defaultOf(ProjectQuota.PROCEDURES), quotas.limitOf(PROJECT, ProjectQuota.PROCEDURES));
        assertTrue(quotas.isOverridden(PROJECT, ProjectQuota.SERVICES));
    }

    @Test
    public void test_a_creator_may_not_go_above_the_default_but_may_go_up_to_it() {
        final var limit = quotas.defaultOf(ProjectQuota.COLLECTIONS);
        final var refused = create(CREATOR, quotas("collections", limit + 1));
        assertEquals(ErrorCode.QUOTA_ABOVE_DEFAULT.getCode(), refused.getErrorCode());
        assertTrue(refused.getMessage().contains("collections " + (limit + 1)));
        assertNull(cache.getAdminProjectEntry(PROJECT));
        assertEquals(OperationStatus.OK, create(CREATOR, quotas("collections", limit)).getStatus());
        assertTrue(cache.getAdminProjectEntry(PROJECT).isOwner(CREATOR));
    }

    @Test
    public void test_the_collection_cap_follows_the_override() {
        create(ADMIN, quotas("collections", 1));
        assertEquals(OperationStatus.OK,
                processor.processMessage(new CreateCollectionRequest(PROJECT, "first_coll")).getStatus());
        final var refused = processor.processMessage(new CreateCollectionRequest(PROJECT, "second_coll"));
        assertEquals(ErrorCode.TOO_MANY_COLLECTIONS_FOR_PROJECT.getCode(), refused.getErrorCode());
        assertTrue(refused.getMessage().endsWith("(1)"));
        final var refusals = quotas.refusals(ProjectQuota.COLLECTIONS);
        processor.processMessage(new CreateCollectionRequest(PROJECT, "third_coll"));
        assertEquals(refusals + 1, quotas.refusals(ProjectQuota.COLLECTIONS));
    }

    @Test
    public void test_set_merges_resets_and_answers_every_effective_limit() {
        create(ADMIN, quotas("collections", 2, "services", 3));
        final var response = processor.processMessage(set(quotas("collections", null, "procedures", 7)),
                clientOf(ADMIN));
        assertEquals(OperationStatus.OK, response.getStatus());
        final var reply = (ProjectQuotasResponse) response;
        assertEquals(PROJECT, reply.getProjectName());
        assertEquals(ProjectQuota.values().length, reply.getQuotas().size());
        final var procedures = reply.getQuotas().get("procedures").asJsonObject();
        assertEquals(7.0, procedures.get("limit").asJsonNumber().doubleValue());
        assertTrue(procedures.get("overridden").asJsonBoolean().getValue());
        assertFalse(reply.getQuotas().get("collections").asJsonObject().get("overridden").asJsonBoolean().getValue());
        assertFalse(reply.getQuotas().get("collections").asJsonObject().has("used"));
        assertEquals(Map.of("procedures", 7L, "services", 3L), cache.getAdminProjectEntry(PROJECT).getQuotas());
    }

    @Test
    public void test_an_owner_may_lower_and_restore_but_not_raise_past_the_default() {
        create(CREATOR, null);
        final var owner = clientOf(CREATOR);
        assertEquals(OperationStatus.OK, processor.processMessage(set(quotas("services", 1)), owner).getStatus());
        final var limit = quotas.defaultOf(ProjectQuota.SERVICES);
        assertEquals(OperationStatus.OK, processor.processMessage(set(quotas("services", limit)), owner).getStatus());
        final var refused = processor.processMessage(set(quotas("services", limit + 1)), owner);
        assertEquals(ErrorCode.QUOTA_ABOVE_DEFAULT.getCode(), refused.getErrorCode());
        assertEquals(limit, quotas.limitOf(PROJECT, ProjectQuota.SERVICES));
    }

    @Test
    public void test_only_an_admin_or_an_owner_is_authorized() {
        create(CREATOR, null);
        final var request = set(quotas("services", 1));
        assertTrue(AuthorizationChecker.check(request, cache.getAdminUserEntry(ADMIN)).isAllowed());
        assertTrue(AuthorizationChecker.check(request, cache.getAdminUserEntry(CREATOR)).isAllowed());
        assertFalse(AuthorizationChecker.check(request, cache.getAdminUserEntry(MANAGER)).isAllowed());
    }

    @Test
    public void test_an_unknown_project_is_not_found() {
        final var response = ProjectQuotaOperationHelper.process(set(quotas("services", 1)), ADMIN);
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), response.getErrorCode());
    }

    @Test
    public void test_invalid_quotas_are_refused_before_anything_runs() {
        final var request = new CreateProjectRequest(PROJECT);
        request.setQuotas(quotas("bogus", 1));
        assertFalse(org.ccg.mpp.ops.req.validations.RequestValidator.validate(request).isValid());
        assertFalse(org.ccg.mpp.ops.req.validations.RequestValidator.validate(set(new JsonObject())).isValid());
    }

    @Test
    public void test_stats_report_limits_and_usage_per_project() {
        create(ADMIN, quotas("collections", 4));
        processor.processMessage(new CreateCollectionRequest(PROJECT, "stats_coll"));
        final var project = projectStatsAs(ADMIN);
        final var collections = project.get("quotas").asJsonObject().get("collections").asJsonObject();
        assertEquals(4.0, collections.get("limit").asJsonNumber().doubleValue());
        assertEquals(1.0, collections.get("used").asJsonNumber().doubleValue());
        final var dataBytes = project.get("quotas").asJsonObject().get("dataBytes").asJsonObject();
        assertTrue(dataBytes.get("unlimited").asJsonBoolean().getValue());
        assertFalse(projectStatsAs(MANAGER).has("quotas"));
    }

    private JsonObject projectStatsAs(String username) {
        final var stats = (GetProjectStatsResponse) processor
                .processMessage(new org.ccg.mpp.ops.req.GetProjectStatsRequest(), clientOf(username));
        return stats.getStats().get("projects").asJsonArray().asList().stream().map(JsonBaseElement::asJsonObject)
                .filter(entry -> PROJECT.equals(entry.get("name").asJsonString().getValue())).findFirst().orElseThrow();
    }
}
