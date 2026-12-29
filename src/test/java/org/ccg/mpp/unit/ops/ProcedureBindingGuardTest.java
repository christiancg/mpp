package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.BOUND;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.DEFINER;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.INTRUDER;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.REFUSAL;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.bindSchedule;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.bindTrigger;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.installProcedure;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.refusal;
import static org.ccg.mpp.unit.ops.ProcedureBindingSupport.saveProcedure;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.MiddlewareOperationHelper;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureBindingGuard;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.admin.RestampedRecords;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.req.DeleteProcedureRequest;
import org.ccg.mpp.ops.req.DeleteUserRequest;
import org.ccg.mpp.ops.req.SaveMiddlewareRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProcedureBindingGuardTest {
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final ResourceCache resources = IocContainer.get(ResourceCache.class);

    @BeforeEach
    public void setUp() throws Exception {
        ProcedureBindingSupport.setUp();
        installProcedure(BOUND, "return 1;");
    }

    @AfterEach
    public void tearDown() throws Exception {
        ProcedureBindingSupport.tearDown();
    }

    @Test
    public void test_an_unbound_procedure_is_free_for_any_caller() throws Exception {
        assertNull(refusal(BOUND, INTRUDER));
        assertEquals(OperationStatus.OK, saveProcedure(BOUND, "return 2;", INTRUDER).getStatus());
    }

    @Test
    public void test_a_trigger_bound_by_another_definer_refuses_save_disable_and_delete() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);

        assertEquals(REFUSAL, saveProcedure(BOUND, "return 2;", INTRUDER).getErrorCode());
        final var disable = new SaveProcedureRequest(TestGlobals.PROJECT, BOUND, "return 1;");
        disable.setEnabled(false);
        assertEquals(REFUSAL, ProcedureOperationHelper.executeSave(disable, INTRUDER).getErrorCode());
        assertEquals(REFUSAL, ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, BOUND), INTRUDER).getErrorCode());
        assertTrue(cache.getProcedure(TestGlobals.PROJECT, BOUND).isEnabled());
    }

    @Test
    public void test_a_before_trigger_binding_counts() throws Exception {
        bindTrigger("gate", BOUND, TriggerDefinition.TIMING_BEFORE, DEFINER);

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
    }

    @Test
    public void test_a_schedule_binding_counts() throws Exception {
        bindSchedule("hourly", BOUND, DEFINER);

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
    }

    @Test
    public void test_a_middleware_binding_counts() throws Exception {
        final var request = new SaveMiddlewareRequest(TestGlobals.PROJECT, "auth", MiddlewarePhase.INGRESS);
        request.setProcedureName(BOUND);
        try {
            assertEquals(OperationStatus.OK, MiddlewareOperationHelper.executeSave(request, DEFINER).getStatus());

            assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
            assertNull(refusal(BOUND, DEFINER));
        } finally {
            IocContainer.get(MiddlewareChains.class).forgetProject(TestGlobals.PROJECT);
        }
    }

    @Test
    public void test_a_service_importing_the_procedure_counts_and_an_opaque_one_reaches_every_procedure()
            throws Exception {
        installProcedure("free", "return 2;");
        try {
            assertEquals(OperationStatus.OK,
                    saveService("pool",
                            "import * as bound from \"procedures/" + BOUND + "\";\nexport function get() { return 1; }")
                            .getStatus());

            assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
            assertNull(refusal(BOUND, DEFINER));
            assertNull(refusal("free", INTRUDER));

            assertEquals(OperationStatus.OK,
                    saveService("opaque", "import script from \"script\";\nexport function get() { return 1; }")
                            .getStatus());
            assertEquals(REFUSAL, refusal("free", INTRUDER).getErrorCode());
        } finally {
            for (final var name : List.of("pool", "opaque")) {
                fs.metadataFiles().deleteResource(TestGlobals.PROJECT, name);
                resources.remove(TestGlobals.PROJECT, name);
            }
        }
    }

    @Test
    public void test_a_service_save_waits_for_the_procedures_lock_a_procedure_write_holds() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        final CompletableFuture<OperationResponse> service;
        try (var saver = Executors.newVirtualThreadPerTaskExecutor()) {
            locks.lock(TestGlobals.PROJECT, Globals.PROCEDURES_FOLDER);
            try {
                assertEquals(OperationStatus.OK,
                        CompletableFuture.supplyAsync(ProcedureBindingGuardTest::saveLimitsConfig, saver)
                                .get(20, TimeUnit.SECONDS).getStatus());
                service = CompletableFuture
                        .supplyAsync(() -> saveService("late", "export function get() { return 1; }"), saver);

                assertThrows(TimeoutException.class, () -> service.get(300, TimeUnit.MILLISECONDS));
                assertNull(resources.get(TestGlobals.PROJECT, "late"));
            } finally {
                locks.release(TestGlobals.PROJECT, Globals.PROCEDURES_FOLDER);
            }

            assertEquals(OperationStatus.OK, service.get(20, TimeUnit.SECONDS).getStatus());
        } finally {
            for (final var name : List.of("late", "limits")) {
                fs.metadataFiles().deleteResource(TestGlobals.PROJECT, name);
                resources.remove(TestGlobals.PROJECT, name);
            }
        }
    }

    private static OperationResponse saveLimitsConfig() {
        final var request = new SaveResourceRequest(TestGlobals.PROJECT, "limits", ResourceDefinition.CONFIG);
        request.setValue(new JsonNumber(1));
        return ResourceOperationHelper.process(request, DEFINER);
    }

    private static OperationResponse saveService(String name, String source) {
        final var request = new SaveResourceRequest(TestGlobals.PROJECT, name, ResourceDefinition.SERVICE);
        request.setSource(source);
        return ResourceOperationHelper.process(request, DEFINER);
    }

    @Test
    public void test_the_definer_may_overwrite_its_own_binding() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);

        assertNull(refusal(BOUND, DEFINER));
        assertEquals(OperationStatus.OK, saveProcedure(BOUND, "return 2;", DEFINER).getStatus());
    }

    @Test
    public void test_a_project_owner_and_an_admin_may_overwrite() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);
        AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of("owner"));
        assertEquals(OperationStatus.OK, TestUtils.createAdmin("root").getStatus());

        assertNull(refusal(BOUND, "owner"));
        assertNull(refusal(BOUND, "root"));
        assertEquals(OperationStatus.OK, saveProcedure(BOUND, "return 2;", "owner").getStatus());
        assertEquals(OperationStatus.OK, saveProcedure(BOUND, "return 3;", "root").getStatus());
    }

    @Test
    public void test_a_binding_by_the_caller_alone_does_not_refuse() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, INTRUDER);
        bindSchedule("hourly", BOUND, INTRUDER);

        assertNull(refusal(BOUND, INTRUDER));
    }

    @Test
    public void test_a_binding_by_two_definers_refuses_the_one_who_is_neither() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);
        bindSchedule("hourly", BOUND, "carol");

        assertEquals(REFUSAL, refusal(BOUND, DEFINER).getErrorCode());
        assertEquals(REFUSAL, refusal(BOUND, "carol").getErrorCode());
        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
    }

    @Test
    public void test_a_procedure_imported_by_a_bound_procedure_is_protected() throws Exception {
        installProcedure("leaf", "export const v = 1;");
        installProcedure("middle", "import { v } from 'procedures/leaf'; export const w = v;");
        installProcedure("entry", "import { w } from 'procedures/middle'; return w;");
        installProcedure("unrelated", "return 0;");
        bindTrigger("audit", "entry", TriggerDefinition.TIMING_AFTER, DEFINER);

        assertEquals(REFUSAL, refusal("middle", INTRUDER).getErrorCode());
        assertEquals(REFUSAL, refusal("leaf", INTRUDER).getErrorCode());
        assertNull(refusal("unrelated", INTRUDER));
        assertNull(refusal("Leaf", INTRUDER));
    }

    @Test
    public void test_a_cyclic_import_graph_terminates() throws Exception {
        installProcedure("ring_a", "export const a = 1;");
        installProcedure("ring_b", "import { a } from 'procedures/ring_a'; export const b = a;");
        installProcedure("ring_a",
                "import { b } from 'procedures/ring_b'; import * as me from 'procedures/ring_a'; export const a = 1;");
        bindTrigger("audit", "ring_a", TriggerDefinition.TIMING_AFTER, DEFINER);

        assertEquals(REFUSAL, refusal("ring_b", INTRUDER).getErrorCode());
        assertNull(refusal("elsewhere", INTRUDER));
    }

    @Test
    public void test_an_opaque_importer_protects_every_name_including_new_ones() throws Exception {
        installProcedure("dyn", "const n = 'x'; await import('procedures/' + n); return 1;");
        bindTrigger("audit", "dyn", TriggerDefinition.TIMING_AFTER, DEFINER);

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
        assertEquals(REFUSAL, saveProcedure("brand_new", "return 1;", INTRUDER).getErrorCode());
        assertNull(cache.getProcedure(TestGlobals.PROJECT, "brand_new"));
    }

    @Test
    public void test_a_null_acting_user_is_refused_when_a_foreign_binding_exists() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);

        assertEquals(REFUSAL, refusal(BOUND, null).getErrorCode());
    }

    @Test
    public void test_a_disabled_bound_procedure_still_counts() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);
        final var disable = new SaveProcedureRequest(TestGlobals.PROJECT, BOUND, "return 1;");
        disable.setEnabled(false);
        assertEquals(OperationStatus.OK, ProcedureOperationHelper.executeSave(disable, DEFINER).getStatus());

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
    }

    @Test
    public void test_a_deleted_definers_binding_still_counts() throws Exception {
        assertEquals(OperationStatus.OK, TestUtils.createAdmin("root").getStatus());
        assertEquals(OperationStatus.OK, TestUtils.createAdmin("carol").getStatus());
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, "carol");
        final var delete = new DeleteUserRequest();
        delete.setUsername("carol");
        assertEquals(OperationStatus.OK,
                UserOperationHelper.processDeleteUser(delete, new RestampedRecords()).getStatus());
        assertNull(cache.getAdminUserEntry("carol"));

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
    }

    @Test
    public void test_a_binding_whose_procedure_was_deleted_reaches_only_its_name() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);
        fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, BOUND);
        cache.removeProcedure(TestGlobals.PROJECT, BOUND);

        assertEquals(REFUSAL, refusal(BOUND, INTRUDER).getErrorCode());
        assertNull(refusal("other", INTRUDER));
    }

    @Test
    public void test_the_refusal_names_no_definer() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);

        final var refused = ProcedureBindingGuard.refusal(OperationType.DELETE_PROCEDURE, TestGlobals.PROJECT, BOUND,
                INTRUDER);

        assertNotNull(refused);
        assertEquals(OperationType.DELETE_PROCEDURE, refused.getType());
        assertEquals(OperationStatus.FORBIDDEN, refused.getStatus());
        assertEquals("Procedure '" + BOUND
                + "' is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user;"
                + " only that user, a project owner or an admin may change it", refused.getMessage());
        assertFalse(refused.getMessage().contains(DEFINER));
        assertFalse(refused.getMessage().contains("audit"));
    }

    @Test
    public void test_an_unreadable_definition_propagates_as_a_read_failure() throws Exception {
        bindTrigger("audit", BOUND, TriggerDefinition.TIMING_AFTER, DEFINER);
        fs.metadataFiles().writeTriggers(TestGlobals.PROJECT, TestGlobals.COLL, "{not json");
        cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);

        assertThrows(MetadataReadException.class, () -> refusal(BOUND, INTRUDER));
    }
}
