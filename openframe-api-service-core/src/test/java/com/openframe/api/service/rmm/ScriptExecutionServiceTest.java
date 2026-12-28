package com.openframe.api.service.rmm;

import com.openframe.api.dto.rmm.execution.ScriptExecutionFilterInput;
import com.openframe.api.dto.rmm.execution.ScriptExecutionResponse;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.rmm.script.ScriptExecutionService;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.ScriptExecution;

import java.util.Optional;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.api.mapper.ScriptExecutionMapper;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.filter.ExecutionOwnerScope;
import com.openframe.data.document.rmm.filter.ScriptExecutionQueryFilter;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScriptExecutionServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String EXECUTION_ID = "exec-abc";
    private static final String SCRIPT_ID = "script-1";
    private static final String MACHINE_ID = "machine-42";
    private static final Integer TIMEOUT_SECONDS = 90;
    private static final String INITIATED_BY = "user-mr-anderson";

    @Mock
    private ScriptExecutionRepository scriptExecutionRepository;
    @Mock
    private TenantIdProvider tenantIdProvider;
    @Mock
    private TestRunPolicy testRunPolicy;
    @Mock
    private ApiAudit apiAudit;

    @Captor
    private ArgumentCaptor<ScriptExecutionQueryFilter> queryFilterCaptor;

    private ScriptExecutionService service;

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        service = new ScriptExecutionService(scriptExecutionRepository, tenantIdProvider, new ScriptExecutionMapper(),
                testRunPolicy, apiAudit);
        lenient().when(scriptExecutionRepository.saveQueued(any(RunningExecutionRows.class)))
                .thenAnswer(inv -> rowsFrom(inv.getArgument(0)));
    }

    private static List<ScriptExecution> rowsFrom(RunningExecutionRows r) {
        return r.getMachineIds().stream()
                .map(machineId -> ScriptExecution.builder()
                        .tenantId(r.getTenantId()).executionId(r.getExecutionId()).scriptId(r.getScriptId())
                        .scheduleId(r.getScheduleId()).machineId(machineId).privilegeLevel(r.getPrivilegeLevel())
                        .timeoutSeconds(r.getTimeoutSeconds()).initiatedBy(r.getInitiatedBy()).source(r.getSource())
                        .packageManager(r.getPackageManager()).packageName(r.getPackageName())
                        .softwareAction(r.getSoftwareAction()).status(ExecutionStatus.QUEUED)
                        .testRun(r.isTestRun())
                        .build())
                .toList();
    }

    @Test
    @DisplayName("create: a test run is recorded as such")
    void create_marksATestRun() {
        when(testRunPolicy.isTestRun()).thenReturn(true);

        service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.ADMIN, TIMEOUT_SECONDS,
                INITIATED_BY, ExecutionSource.MANUAL);

        assertThat(savedRows().isTestRun()).isTrue();
    }

    @Test
    @DisplayName("create: a regular run is not a test run")
    void create_regularRunIsNotATestRun() {
        service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.ADMIN, TIMEOUT_SECONDS,
                INITIATED_BY, ExecutionSource.MANUAL);

        assertThat(savedRows().isTestRun()).isFalse();
    }

    @Test
    @DisplayName("createBatch: an ad-hoc batch of a test run is recorded as such")
    void createBatch_marksAnAdHocTestRun() {
        when(testRunPolicy.isTestRun()).thenReturn(true);

        service.createBatch(EXECUTION_ID, SCRIPT_ID, null, List.of(MACHINE_ID), PrivilegeLevel.ADMIN,
                TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.MANUAL);

        assertThat(savedRows().isTestRun()).isTrue();
    }

    @Test
    @DisplayName("createBatch: a schedule run stays visible even in test mode — its parent schedule row is never hidden")
    void createBatch_scheduleRunIsNeverATestRun() {
        lenient().when(testRunPolicy.isTestRun()).thenReturn(true);

        service.createBatch(EXECUTION_ID, SCRIPT_ID, "schedule-1", List.of(MACHINE_ID), PrivilegeLevel.ADMIN,
                TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.SCHEDULED);

        assertThat(savedRows().isTestRun()).isFalse();
    }

    @Test
    void createSoftwareBatch_orderedByAnEvent_rowsLinkedToIt() {
        // setup
        when(apiAudit.parentEventId()).thenReturn("event-parent");
        when(apiAudit.rootEventId()).thenReturn("event-root");
        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);

        // execution
        service.createSoftwareBatch(EXECUTION_ID, SCRIPT_ID, List.of(MACHINE_ID), PrivilegeLevel.ADMIN,
                TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.MANUAL, PackageManagerType.BREW, "firefox",
                SoftwareAction.INSTALL);

        // verifications
        verify(scriptExecutionRepository).saveRunning(rows.capture());
        assertThat(rows.getValue())
                .extracting(RunningExecutionRows::getParentEventId, RunningExecutionRows::getRootEventId)
                .containsExactly("event-parent", "event-root");
    }

    private RunningExecutionRows savedRows() {
        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("get: returns the mapped execution when it exists in the current tenant")
    void get_returnsWhenPresent() {
        ScriptExecution row = ScriptExecution.builder()
                .id("doc-1").tenantId(TENANT_ID).executionId(EXECUTION_ID).scriptId(SCRIPT_ID).machineId(MACHINE_ID)
                .build();
        when(scriptExecutionRepository.findByTenantIdAndId(TENANT_ID, "doc-1")).thenReturn(Optional.of(row));

        assertThat(service.get("doc-1").getId()).isEqualTo("doc-1");
    }

    @Test
    @DisplayName("get: throws NotFoundException when the id is absent (or in another tenant)")
    void get_throwsWhenMissing() {
        when(scriptExecutionRepository.findByTenantIdAndId(TENANT_ID, "missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get("missing")).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("create: hands the repository a RunningExecutionRows with tenant scope + scriptId + one machine (no schedule origin), and maps the saved row to a DTO")
    void create_forwardsRunningExecutionRows() {
        when(apiAudit.parentEventId()).thenReturn("event-parent");
        when(apiAudit.rootEventId()).thenReturn("event-root");
        ScriptExecutionResponse result = service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.ADMIN, TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.MANUAL);

        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        RunningExecutionRows request = captor.getValue();

        assertThat(request.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(request.getExecutionId()).isEqualTo(EXECUTION_ID);
        assertThat(request.getScriptId()).isEqualTo(SCRIPT_ID);
        assertThat(request.getScheduleId()).isNull();               // ad-hoc run — no schedule origin
        assertThat(request.getMachineIds()).containsExactly(MACHINE_ID);
        assertThat(request.getPrivilegeLevel()).isEqualTo(PrivilegeLevel.ADMIN);
        assertThat(request.getTimeoutSeconds()).isEqualTo(TIMEOUT_SECONDS);
        assertThat(request.getInitiatedBy()).isEqualTo(INITIATED_BY);
        assertThat(request.getSource()).isEqualTo(ExecutionSource.MANUAL);
        assertThat(request.getPackageName()).isNull();

        assertThat(result.getExecutionId()).isEqualTo(EXECUTION_ID);
        assertThat(result.getScriptId()).isEqualTo(SCRIPT_ID);
        assertThat(result.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(result.getInitiatedBy()).isEqualTo(INITIATED_BY);
        assertThat(request.getParentEventId()).isEqualTo("event-parent");
        assertThat(request.getRootEventId()).isEqualTo("event-root");
    }

    @Test
    @DisplayName("create: tenantId is taken from TenantIdProvider, NOT from any caller-supplied input — locks in the pod-scoped tenant contract")
    void create_alwaysUsesTenantIdProvider() {
        service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.USER, TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.MANUAL);

        verify(tenantIdProvider).getTenantId();
        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        assertThat(captor.getValue().getTenantId()).isEqualTo(TENANT_ID);
    }

    @Test
    @DisplayName("create: a null initiatedBy is forwarded as null — defensive fallback so an authenticated request without a fully-formed principal still produces a History row instead of NPE-ing the whole dispatch")
    void create_acceptsNullInitiatedBy() {
        service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.ADMIN, TIMEOUT_SECONDS, null, ExecutionSource.MANUAL);

        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        assertThat(captor.getValue().getInitiatedBy()).isNull();
    }

    @Test
    @DisplayName("create: privilegeLevel is forwarded verbatim — USER vs ADMIN reaches the request exactly as the dispatch carried it")
    void create_forwardsPrivilegeLevelVerbatim() {
        service.create(EXECUTION_ID, SCRIPT_ID, MACHINE_ID, PrivilegeLevel.USER, TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.MANUAL);

        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        assertThat(captor.getValue().getPrivilegeLevel()).isEqualTo(PrivilegeLevel.USER);
    }

    @Test
    @DisplayName("createBatch: forwards ALL target machineIds under one shared executionId + scheduleId to the repository, and maps one DTO per saved row")
    void createBatch_forwardsAllMachinesUnderSharedExecution() {
        when(apiAudit.parentEventId()).thenReturn("event-parent");
        when(apiAudit.rootEventId()).thenReturn("event-root");
        List<String> machines = List.of("m-1", "m-2", "m-3");

        List<ScriptExecutionResponse> results = service.createBatch(EXECUTION_ID, SCRIPT_ID, "sched-1", machines,
                PrivilegeLevel.ADMIN, TIMEOUT_SECONDS, INITIATED_BY, ExecutionSource.SCHEDULED);

        ArgumentCaptor<RunningExecutionRows> captor = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(captor.capture());
        RunningExecutionRows request = captor.getValue();

        assertThat(request.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(request.getExecutionId()).isEqualTo(EXECUTION_ID);
        assertThat(request.getScriptId()).isEqualTo(SCRIPT_ID);
        assertThat(request.getScheduleId()).isEqualTo("sched-1");
        assertThat(request.getMachineIds()).containsExactlyElementsOf(machines);
        assertThat(request.getPrivilegeLevel()).isEqualTo(PrivilegeLevel.ADMIN);
        assertThat(request.getTimeoutSeconds()).isEqualTo(TIMEOUT_SECONDS);
        assertThat(request.getInitiatedBy()).isEqualTo(INITIATED_BY);
        assertThat(request.getSource()).isEqualTo(ExecutionSource.SCHEDULED);

        assertThat(results).extracting(ScriptExecutionResponse::getMachineId).containsExactlyElementsOf(machines);
        assertThat(request.getParentEventId()).isEqualTo("event-parent");
        assertThat(request.getRootEventId()).isEqualTo("event-root");
    }

    @Test
    @DisplayName("list: translates the API ScriptExecutionFilterInput (statuses) into the data-layer ScriptExecutionQueryFilter and forwards it to BOTH the count and the page query")
    void list_translatesStatusFilterToRepository() {
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .statuses(List.of(ExecutionStatus.SUCCESS, ExecutionStatus.FAILED))
                .build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), any()))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), filter, null, null, pagination);

        ArgumentCaptor<ScriptExecutionQueryFilter> pageFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), pageFilter.capture(), any(), any(), any(), anyBoolean(), anyInt(), any());
        assertThat(pageFilter.getValue().getStatuses())
                .containsExactly(ExecutionStatus.SUCCESS, ExecutionStatus.FAILED);

        ArgumentCaptor<ScriptExecutionQueryFilter> countFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).count(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), countFilter.capture(), any());
        assertThat(countFilter.getValue().getStatuses())
                .containsExactly(ExecutionStatus.SUCCESS, ExecutionStatus.FAILED);
    }

    @Test
    @DisplayName("list: translates the API initiatorIds into the data-layer ScriptExecutionQueryFilter.initiatedByIds and forwards it to BOTH the count and the page query")
    void list_translatesInitiatorFilterToRepository() {
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .initiatorIds(List.of("user-1", "user-2"))
                .build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), any()))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), filter, null, null, pagination);

        ArgumentCaptor<ScriptExecutionQueryFilter> pageFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), pageFilter.capture(), any(), any(), any(), anyBoolean(), anyInt(), any());
        assertThat(pageFilter.getValue().getInitiatedByIds()).containsExactly("user-1", "user-2");

        ArgumentCaptor<ScriptExecutionQueryFilter> countFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).count(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), countFilter.capture(), any());
        assertThat(countFilter.getValue().getInitiatedByIds()).containsExactly("user-1", "user-2");
    }

    @Test
    @DisplayName("list: translates the API machineIds into ScriptExecutionQueryFilter.machineIds and forwards it to BOTH the count and the page query")
    void list_translatesMachineIdsFilterToRepository() {
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .machineIds(List.of("m-1", "m-2"))
                .build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), any()))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), filter, null, null, pagination);

        ArgumentCaptor<ScriptExecutionQueryFilter> pageFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), pageFilter.capture(), any(), any(), any(), anyBoolean(), anyInt(), any());
        assertThat(pageFilter.getValue().getMachineIds()).containsExactly("m-1", "m-2");

        ArgumentCaptor<ScriptExecutionQueryFilter> countFilter = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).count(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), countFilter.capture(), any());
        assertThat(countFilter.getValue().getMachineIds()).containsExactly("m-1", "m-2");
    }

    @Test
    void list_executionIdsFilter_forwardedToPageAndCount() {
        // setup
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .executionIds(List.of("run-a", "run-b"))
                .build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        ExecutionOwnerScope owner = ExecutionOwnerScope.forSchedule("schedule-1");

        // execution
        service.list(owner, filter, null, null, pagination);

        // verifications
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(owner), queryFilterCaptor.capture(), isNull(),
                eq(Sort.Direction.DESC), isNull(), eq(false), eq(11), isNull());
        verify(scriptExecutionRepository).count(eq(TENANT_ID), eq(owner), queryFilterCaptor.capture(), isNull());
        assertThat(queryFilterCaptor.getAllValues())
                .extracting(ScriptExecutionQueryFilter::getExecutionIds)
                .containsOnly(List.of("run-a", "run-b"));
    }

    @Test
    @DisplayName("list: forwards the raw search term to BOTH the count and the page query")
    void list_forwardsSearchToRepository() {
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), eq("disk")))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), null, "disk", null, pagination);

        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), eq("disk"));
        verify(scriptExecutionRepository).count(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), eq("disk"));
    }

    @Test
    @DisplayName("list: a non-null filter with null statuses still forwards a (non-null) query filter carrying null statuses — the repo treats it as no constraint")
    void list_filterWithNullStatuses_forwardsQueryFilter() {
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder().build(); // statuses == null
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), any()))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), filter, null, null, pagination);

        ArgumentCaptor<ScriptExecutionQueryFilter> captor = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), captor.capture(), any(), any(), any(), anyBoolean(), anyInt(), any());
        assertThat(captor.getValue()).isNotNull();
        assertThat(captor.getValue().getStatuses()).isNull();
    }

    @Test
    @DisplayName("list: a null filter still forwards the service-level source exclusion — bootstrap runs never reach History")
    void list_nullFilter_forwardsSourceExclusion() {
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(10).build();
        when(scriptExecutionRepository.findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), any(), any(), any(), any(), anyBoolean(), anyInt(), any()))
                .thenReturn(List.of());

        service.list(ExecutionOwnerScope.forScript(SCRIPT_ID), null, null, null, pagination);

        ArgumentCaptor<ScriptExecutionQueryFilter> forwarded = ArgumentCaptor.forClass(ScriptExecutionQueryFilter.class);
        verify(scriptExecutionRepository).findPage(eq(TENANT_ID), eq(ExecutionOwnerScope.forScript(SCRIPT_ID)), forwarded.capture(), any(), any(), any(), anyBoolean(), anyInt(), any());
        assertThat(forwarded.getValue().getExcludedSources()).containsExactly(ExecutionSource.SYSTEM_BOOTSTRAP);
        assertThat(forwarded.getValue().getStatuses()).isNull();
    }

    @Test
    @DisplayName("findById: tenant-scoped lookup by the row's Mongo _id, mapped — backs Relay node(id) refetch")
    void findById_whenFound_returnsResponse() {
        ScriptExecution entity = ScriptExecution.builder()
                .id("doc-1").executionId(EXECUTION_ID).scriptId(SCRIPT_ID).build();
        when(scriptExecutionRepository.findByTenantIdAndId(TENANT_ID, "doc-1"))
                .thenReturn(java.util.Optional.of(entity));

        java.util.Optional<ScriptExecutionResponse> result = service.findById("doc-1");

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo("doc-1");
        assertThat(result.get().getExecutionId()).isEqualTo(EXECUTION_ID);
    }

    @Test
    @DisplayName("findById: empty for a missing / other-tenant row")
    void findById_whenMissing_returnsEmpty() {
        when(scriptExecutionRepository.findByTenantIdAndId(TENANT_ID, "doc-x"))
                .thenReturn(java.util.Optional.empty());

        assertThat(service.findById("doc-x")).isEmpty();
    }

    @Test
    @DisplayName("getBatchResults: tenant-scoped read of one row per (executionId, machine); machines with no row yet are omitted")
    void getBatchResults_collectsExistingRowsOnly() {
        ScriptExecution m1 = ScriptExecution.builder()
                .machineId("m-1").executionId(EXECUTION_ID)
                .status(ExecutionStatus.SUCCESS).stdout("ok").build();
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineId(TENANT_ID, EXECUTION_ID, "m-1"))
                .thenReturn(java.util.Optional.of(m1));
        when(scriptExecutionRepository.findByTenantIdAndExecutionIdAndMachineId(TENANT_ID, EXECUTION_ID, "m-2"))
                .thenReturn(java.util.Optional.empty());   // agent hasn't reported yet → omitted

        List<ScriptExecution> results = service.getBatchResults(EXECUTION_ID, List.of("m-1", "m-2"));

        assertThat(results).singleElement().satisfies(r -> {
            assertThat(r.getMachineId()).isEqualTo("m-1");
            assertThat(r.getStdout()).isEqualTo("ok");
            assertThat(r.getStatus()).isEqualTo(ExecutionStatus.SUCCESS);
        });
    }
}
