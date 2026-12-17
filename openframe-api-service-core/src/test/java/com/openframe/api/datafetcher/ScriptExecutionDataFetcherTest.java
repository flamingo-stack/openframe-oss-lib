package com.openframe.api.datafetcher;

import com.openframe.graphql.relay.RelayIdCodec;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.datafetcher.rmm.ScriptExecutionDataFetcher;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.filter.ExecutionOwnerScope;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.rmm.execution.ScriptExecutionFilterInput;
import com.openframe.api.dto.rmm.execution.ScriptExecutionFilters;
import com.openframe.api.dto.rmm.execution.ScriptExecutionResponse;
import com.openframe.api.dto.rmm.script.ScriptFilterOption;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLScriptExecutionMapper;
import com.openframe.api.service.rmm.script.ScriptExecutionFilterService;
import com.openframe.api.service.rmm.script.ScriptExecutionService;
import com.openframe.data.document.device.Machine;
import graphql.relay.Relay;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ScriptExecutionDataFetcher} is a thin GraphQL resolver: the {@code scriptExecutions}
 * query forwards to {@link ScriptExecutionService}, while {@code initiator} and
 * {@code scriptName} are batch-resolved field resolvers (DataLoaders) so the row
 * stores only raw ids. These tests lock that wiring — in particular that the script's
 * display name is resolved at read time from {@code scriptId}, not snapshotted.
 */
@ExtendWith(MockitoExtension.class)
class ScriptExecutionDataFetcherTest {

    @Mock
    private ScriptExecutionService scriptExecutionService;
    @Mock
    private ScriptExecutionFilterService scriptExecutionFilterService;
    @Mock
    private GraphQLScriptExecutionMapper executionMapper;
    @Spy
    private RelayIdCodec relayIdCodec = new RelayIdCodec();
    @Captor
    private ArgumentCaptor<ScriptExecutionFilterInput> filterCaptor;

    @InjectMocks
    private ScriptExecutionDataFetcher dataFetcher;

    @Test
    @DisplayName("scriptExecution: decodes the Relay id and returns the execution from the service (typed node(id) alternative)")
    void scriptExecution_returnsByDecodedGlobalId() {
        String rawId = "doc-1";
        String globalId = new Relay().toGlobalId("ScriptExecution", rawId);
        ScriptExecutionResponse response = ScriptExecutionResponse.builder().id(rawId).build();
        when(scriptExecutionService.get(rawId)).thenReturn(response);

        assertThat(dataFetcher.scriptExecution(globalId)).isSameAs(response);
        verify(scriptExecutionService).get(rawId);
    }

    @Test
    @DisplayName("scriptExecution: also accepts a raw Mongo ObjectId (same permissive decode as the list queries)")
    void scriptExecution_acceptsRawMongoObjectId() {
        String rawId = "6a681dba27c56915cbcaac2d";
        ScriptExecutionResponse response = ScriptExecutionResponse.builder().id(rawId).build();
        when(scriptExecutionService.get(rawId)).thenReturn(response);

        assertThat(dataFetcher.scriptExecution(rawId)).isSameAs(response);
        verify(scriptExecutionService).get(rawId);
    }

    @Test
    @DisplayName("scriptExecutions: decodes scriptId + initiatorIds (User global ids) to raw; machineIds are plain UUIDs passed through untouched")
    void scriptExecutions() {
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .initiatorIds(java.util.List.of(new Relay().toGlobalId("User", "u-1")))
                .machineIds(java.util.List.of("m-1"))   // plain raw machine UUID — NOT Relay-encoded
                .build();
        SortInput sort = SortInput.builder().build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().build();
        CountedGenericQueryResult<ScriptExecutionResponse> result = CountedGenericQueryResult.<ScriptExecutionResponse>builder().build();
        CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> connection =
                CountedGenericConnection.<GenericEdge<ScriptExecutionResponse>>builder().build();

        // The UI sends the Relay global id; the resolver must decode it to the raw Script id before querying.
        String globalScriptId = new Relay().toGlobalId("Script", "script-1");
        when(executionMapper.toCursorPaginationCriteria(any(ConnectionArgs.class))).thenReturn(pagination);
        when(scriptExecutionService.list(ExecutionOwnerScope.forScript("script-1"), filter, "disk", sort, pagination)).thenReturn(result);
        when(executionMapper.toConnection(result)).thenReturn(connection);

        assertThat(dataFetcher.scriptExecutions(globalScriptId, filter, "disk", sort, 10, "cursor", null, null))
                .isSameAs(connection);
        assertThat(filter.getInitiatorIds()).containsExactly("u-1");   // User global id → decoded (in)
        assertThat(filter.getMachineIds()).containsExactly("m-1");     // raw machine UUID → passed through untouched
        verify(scriptExecutionService).list(ExecutionOwnerScope.forScript("script-1"), filter, "disk", sort, pagination);
    }

    @Test
    @DisplayName("scriptExecutionFilters: decodes scriptId/initiatorIds (User) on the way IN and re-encodes the initiators facet on the way OUT; machineIds are plain UUIDs passed through untouched")
    void scriptExecutionFilters() {
        ScriptExecutionFilters filters = ScriptExecutionFilters.builder()
                .initiators(java.util.List.of(ScriptFilterOption.builder().value("u-1").label("Neo").count(2).build()))
                .filteredCount(3).build();
        ScriptExecutionFilterInput input = ScriptExecutionFilterInput.builder()
                .initiatorIds(java.util.List.of(new Relay().toGlobalId("User", "u-1")))
                .machineIds(java.util.List.of("m-1"))   // plain raw machine UUID — NOT Relay-encoded
                .build();
        when(scriptExecutionFilterService.getExecutionFilters(ExecutionOwnerScope.forScript("script-1"), input, "alice")).thenReturn(filters);

        // Relay global ids in → raw Script id + raw initiatorIds forwarded to the filter service; machineIds untouched.
        String globalScriptId = new Relay().toGlobalId("Script", "script-1");
        assertThat(dataFetcher.scriptExecutionFilters(globalScriptId, input, "alice")).isSameAs(filters);
        assertThat(input.getInitiatorIds()).containsExactly("u-1");   // User global id → decoded (in)
        assertThat(input.getMachineIds()).containsExactly("m-1");     // raw machine UUID → passed through untouched
        // initiators facet value → User global id (out), so it round-trips with initiatorIds
        assertThat(filters.getInitiators()).singleElement()
                .satisfies(o -> assertThat(o.getValue()).isEqualTo(new Relay().toGlobalId("User", "u-1")));
        verify(scriptExecutionFilterService).getExecutionFilters(ExecutionOwnerScope.forScript("script-1"), input, "alice");
    }

    @Test
    @DisplayName("scheduleExecutions: accepts a raw Mongo ObjectId (24 hex) as scheduleId — deep-link URLs like /schedules/{id}/executions don't Relay-encode")
    void scheduleExecutions_acceptsRawMongoObjectId() {
        String rawScheduleId = "6a681dba27c56915cbcaac2d";   // 24 hex, real Mongo ObjectId shape
        SortInput sort = SortInput.builder().build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().build();
        CountedGenericQueryResult<ScriptExecutionResponse> result = CountedGenericQueryResult.<ScriptExecutionResponse>builder().build();
        CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> connection =
                CountedGenericConnection.<GenericEdge<ScriptExecutionResponse>>builder().build();
        when(executionMapper.toCursorPaginationCriteria(any(ConnectionArgs.class))).thenReturn(pagination);
        when(scriptExecutionService.list(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null, sort, pagination)).thenReturn(result);
        when(executionMapper.toConnection(result)).thenReturn(connection);

        assertThat(dataFetcher.scheduleExecutions(rawScheduleId, null, null, sort, 10, null, null, null))
                .isSameAs(connection);
        verify(scriptExecutionService).list(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null, sort, pagination);
    }

    @Test
    @DisplayName("scheduleExecutions: still accepts a Relay-encoded scheduleId — Node-navigated callers keep working")
    void scheduleExecutions_acceptsRelayGlobalId() {
        String rawScheduleId = "sch-1";
        String globalScheduleId = new Relay().toGlobalId("ScriptSchedule", rawScheduleId);
        SortInput sort = SortInput.builder().build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().build();
        CountedGenericQueryResult<ScriptExecutionResponse> result = CountedGenericQueryResult.<ScriptExecutionResponse>builder().build();
        CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> connection =
                CountedGenericConnection.<GenericEdge<ScriptExecutionResponse>>builder().build();
        when(executionMapper.toCursorPaginationCriteria(any(ConnectionArgs.class))).thenReturn(pagination);
        when(scriptExecutionService.list(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null, sort, pagination)).thenReturn(result);
        when(executionMapper.toConnection(result)).thenReturn(connection);

        assertThat(dataFetcher.scheduleExecutions(globalScheduleId, null, null, sort, 10, null, null, null))
                .isSameAs(connection);
        verify(scriptExecutionService).list(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null, sort, pagination);
    }

    @Test
    void scheduleExecutions_executionIdsFilter_forwardedRawToService() {
        // setup
        String rawScheduleId = "6a681dba27c56915cbcaac2d";
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .executionIds(List.of("run-a"))
                .build();

        // execution
        dataFetcher.scheduleExecutions(rawScheduleId, filter, "disk", null, 20, null, null, null);

        // verifications
        verify(scriptExecutionService).list(eq(ExecutionOwnerScope.forSchedule(rawScheduleId)), filterCaptor.capture(),
                eq("disk"), isNull(), isNull());
        assertThat(filterCaptor.getValue().getExecutionIds()).containsExactly("run-a");
    }

    @Test
    void scheduleExecutionFilters_executionIdsFilter_forwardedRawToFilterService() {
        // setup
        String rawScheduleId = "6a681dba27c56915cbcaac2d";
        ScriptExecutionFilterInput filter = ScriptExecutionFilterInput.builder()
                .executionIds(List.of("run-a"))
                .build();
        ScriptExecutionFilters filters = ScriptExecutionFilters.builder().filteredCount(0).build();
        when(scriptExecutionFilterService.getExecutionFilters(ExecutionOwnerScope.forSchedule(rawScheduleId), filter, "disk"))
                .thenReturn(filters);

        // execution
        dataFetcher.scheduleExecutionFilters(rawScheduleId, filter, "disk");

        // verifications
        verify(scriptExecutionFilterService).getExecutionFilters(eq(ExecutionOwnerScope.forSchedule(rawScheduleId)),
                filterCaptor.capture(), eq("disk"));
        assertThat(filterCaptor.getValue().getExecutionIds()).containsExactly("run-a");
    }

    @Test
    @DisplayName("scheduleExecutionFilters: raw Mongo ObjectId scheduleId is accepted — same permissive decode as scheduleExecutions")
    void scheduleExecutionFilters_acceptsRawMongoObjectId() {
        String rawScheduleId = "6a681dba27c56915cbcaac2d";
        ScriptExecutionFilters filters = ScriptExecutionFilters.builder().filteredCount(0).build();
        when(scriptExecutionFilterService.getExecutionFilters(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null)).thenReturn(filters);

        assertThat(dataFetcher.scheduleExecutionFilters(rawScheduleId, null, null)).isSameAs(filters);
        verify(scriptExecutionFilterService).getExecutionFilters(ExecutionOwnerScope.forSchedule(rawScheduleId), null, null);
    }

    @Test
    @DisplayName("softwareExecutions: scopes the list by the package identity (manager + name + action), not by scriptId")
    void softwareExecutions_scopesByPackage() {
        SortInput sort = SortInput.builder().build();
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().build();
        CountedGenericQueryResult<ScriptExecutionResponse> result = CountedGenericQueryResult.<ScriptExecutionResponse>builder().build();
        CountedGenericConnection<GenericEdge<ScriptExecutionResponse>> connection =
                CountedGenericConnection.<GenericEdge<ScriptExecutionResponse>>builder().build();
        ExecutionOwnerScope owner = ExecutionOwnerScope.forSoftware(PackageManagerType.BREW, "google-chrome", SoftwareAction.UPDATE);
        when(executionMapper.toCursorPaginationCriteria(any(ConnectionArgs.class))).thenReturn(pagination);
        when(scriptExecutionService.list(owner, null, null, sort, pagination)).thenReturn(result);
        when(executionMapper.toConnection(result)).thenReturn(connection);

        assertThat(dataFetcher.softwareExecutions(PackageManagerType.BREW, "google-chrome", SoftwareAction.UPDATE,
                null, null, sort, 10, null, null, null)).isSameAs(connection);
        verify(scriptExecutionService).list(owner, null, null, sort, pagination);
    }

    @Test
    @DisplayName("softwareExecutionFilters: facets scoped by the same package identity")
    void softwareExecutionFilters_scopesByPackage() {
        ScriptExecutionFilters filters = ScriptExecutionFilters.builder().filteredCount(0).build();
        ExecutionOwnerScope owner = ExecutionOwnerScope.forSoftware(PackageManagerType.WINGET, "Google.Chrome", SoftwareAction.INSTALL);
        when(scriptExecutionFilterService.getExecutionFilters(owner, null, null)).thenReturn(filters);

        assertThat(dataFetcher.softwareExecutionFilters(PackageManagerType.WINGET, "Google.Chrome", SoftwareAction.INSTALL, null, null))
                .isSameAs(filters);
        verify(scriptExecutionFilterService).getExecutionFilters(owner, null, null);
    }

    @Test
    @DisplayName("scriptName: resolved at read time from the row's scriptId via the scriptDataLoader (NOT snapshotted on the row)")
    void scriptName_resolvedViaLoader() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().scriptId("script-1").build()).when(dfe).getSource();
        @SuppressWarnings("unchecked")
        DataLoader<String, ScriptResponse> loader = mock(DataLoader.class);
        doReturn(loader).when(dfe).getDataLoader("scriptDataLoader");
        when(loader.load("script-1"))
                .thenReturn(CompletableFuture.completedFuture(ScriptResponse.builder().id("script-1").name("disk usage").build()));

        assertThat(dataFetcher.scriptName(dfe).get()).isEqualTo("disk usage");
    }

    @Test
    @DisplayName("scriptName: a null scriptId short-circuits to null — no DataLoader interaction")
    void scriptName_nullScriptId_returnsNull() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().scriptId(null).build()).when(dfe).getSource();

        assertThat(dataFetcher.scriptName(dfe).get()).isNull();
        verify(dfe, org.mockito.Mockito.never()).getDataLoader(any(String.class));
    }

    @Test
    @DisplayName("scriptName: an unresolvable script (loader returns null) maps to a null name rather than failing the field")
    void scriptName_scriptMissing_returnsNull() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().scriptId("script-gone").build()).when(dfe).getSource();
        @SuppressWarnings("unchecked")
        DataLoader<String, ScriptResponse> loader = mock(DataLoader.class);
        doReturn(loader).when(dfe).getDataLoader("scriptDataLoader");
        when(loader.load("script-gone")).thenReturn(CompletableFuture.completedFuture(null));

        assertThat(dataFetcher.scriptName(dfe).get()).isNull();
    }

    @Test
    @DisplayName("initiator: resolved via the userDataLoader from the row's initiatedBy")
    void initiator_resolvedViaLoader() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().initiatedBy("user-1").build()).when(dfe).getSource();
        @SuppressWarnings("unchecked")
        DataLoader<String, UserResponse> loader = mock(DataLoader.class);
        doReturn(loader).when(dfe).getDataLoader("userDataLoader");
        UserResponse user = UserResponse.builder().id("user-1").build();
        when(loader.load("user-1")).thenReturn(CompletableFuture.completedFuture(user));

        assertThat(dataFetcher.initiator(dfe).get()).isSameAs(user);
    }

    @Test
    @DisplayName("initiator: a null initiatedBy short-circuits to null — no DataLoader interaction")
    void initiator_nullInitiatedBy_returnsNull() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().initiatedBy(null).build()).when(dfe).getSource();

        assertThat(dataFetcher.initiator(dfe).get()).isNull();
        verifyNoInteractions(scriptExecutionService);
    }

    @Test
    @DisplayName("machine: resolved via the machineDataLoader from the row's machineId (raw machineId is not exposed)")
    void machine_resolvedViaLoader() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().machineId("machine-1").build()).when(dfe).getSource();
        @SuppressWarnings("unchecked")
        DataLoader<String, Machine> loader = mock(DataLoader.class);
        doReturn(loader).when(dfe).getDataLoader("machineDataLoader");
        Machine machine = new Machine();
        when(loader.load("machine-1")).thenReturn(CompletableFuture.completedFuture(machine));

        assertThat(dataFetcher.machine(dfe).get()).isSameAs(machine);
    }

    @Test
    @DisplayName("machine: a null machineId short-circuits to null — no DataLoader interaction")
    void machine_nullMachineId_returnsNull() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().machineId(null).build()).when(dfe).getSource();

        assertThat(dataFetcher.machine(dfe).get()).isNull();
        verify(dfe, org.mockito.Mockito.never()).getDataLoader(any(String.class));
    }

    @Test
    @DisplayName("machine: an unresolvable machine (loader returns null — e.g. deleted device) maps to a null field rather than failing")
    void machine_machineMissing_returnsNull() throws Exception {
        DgsDataFetchingEnvironment dfe = mock(DgsDataFetchingEnvironment.class);
        doReturn(ScriptExecutionResponse.builder().machineId("machine-gone").build()).when(dfe).getSource();
        @SuppressWarnings("unchecked")
        DataLoader<String, Machine> loader = mock(DataLoader.class);
        doReturn(loader).when(dfe).getDataLoader("machineDataLoader");
        when(loader.load("machine-gone")).thenReturn(CompletableFuture.completedFuture(null));

        assertThat(dataFetcher.machine(dfe).get()).isNull();
    }
}
