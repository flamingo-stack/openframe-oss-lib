package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnLeftOutDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.data.document.device.Machine;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyDataFetcherTest {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";
    private static final String MACHINE_ID = "machine-1";
    private static final List<String> ORGANIZATION_IDS = List.of("org-1");

    @Mock private OsUpdatePolicyService osUpdatePolicyService;
    @Mock private GraphQLDeviceMapper graphQLDeviceMapper;
    @Mock private DeviceService deviceService;
    @Mock private DgsDataFetchingEnvironment dgsDataFetchingEnvironment;
    @Mock private DataLoader<String, Machine> machineDataLoader;
    @InjectMocks private OsUpdatePolicyDataFetcher osUpdatePolicyDataFetcher;

    @Test
    void osUpdatePolicyAssignableDevices_filterPagingSearchAndSort_passedToTheServiceAndItsDevicesReturned() {
        // setup
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().organizationIds(List.of("org-1")).build();
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(20).after("cursor-1").build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(20).build();
        SortInput sortInput = new SortInput();
        CountedGenericQueryResult<Machine> assignableDevices = CountedGenericQueryResult.<Machine>builder().build();
        CountedGenericConnection<GenericEdge<Machine>> deviceConnection =
                CountedGenericConnection.<GenericEdge<Machine>>builder().edges(List.of()).build();
        when(graphQLDeviceMapper.toDeviceFilterCriteria(deviceFilterInput)).thenReturn(deviceFilterCriteria);
        when(graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs)).thenReturn(cursorPaginationCriteria);
        when(osUpdatePolicyService.queryAssignableDevices(
                deviceFilterCriteria, cursorPaginationCriteria, "host", sortInput))
                .thenReturn(assignableDevices);
        when(graphQLDeviceMapper.toDeviceConnection(assignableDevices)).thenReturn(deviceConnection);

        // execution
        CountedGenericConnection<GenericEdge<Machine>> returned = osUpdatePolicyDataFetcher
                .osUpdatePolicyAssignableDevices(deviceFilterInput, 20, "cursor-1", null, null, "host", sortInput);

        // verifications
        assertThat(returned).isSameAs(deviceConnection);
    }

    @Test
    void osUpdatePolicyAssignableDeviceFilters_filterAndSearch_passedToTheServiceAndItsOptionsReturned() {
        // setup
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().organizationIds(List.of("org-1")).build();
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        DeviceFilters deviceFilters = DeviceFilters.builder().filteredCount(4).build();
        when(graphQLDeviceMapper.toDeviceFilterCriteria(deviceFilterInput)).thenReturn(deviceFilterCriteria);
        when(osUpdatePolicyService.getAssignableDeviceFilters(deviceFilterCriteria, "host")).thenReturn(deviceFilters);

        // execution
        DeviceFilters returned =
                osUpdatePolicyDataFetcher.osUpdatePolicyAssignableDeviceFilters(deviceFilterInput, "host");

        // verifications
        assertThat(returned).isSameAs(deviceFilters);
    }

    @Test
    void assignedDevices_policy_itsDevicesListedWithTheFilterPagingSearchAndSortAsked() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2");
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().machineIds(machineIds).build();
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().organizationIds(List.of("org-1")).build();
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        ConnectionArgs connectionArgs = ConnectionArgs.builder().last(10).before("cursor-2").build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(10).build();
        SortInput sortInput = new SortInput();
        CountedGenericQueryResult<Machine> assignedDevices = CountedGenericQueryResult.<Machine>builder().build();
        CountedGenericConnection<GenericEdge<Machine>> deviceConnection =
                CountedGenericConnection.<GenericEdge<Machine>>builder().edges(List.of()).build();
        when(dgsDataFetchingEnvironment.getSource()).thenReturn(osUpdatePolicyResponse);
        when(graphQLDeviceMapper.toDeviceFilterCriteria(deviceFilterInput)).thenReturn(deviceFilterCriteria);
        when(graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs)).thenReturn(cursorPaginationCriteria);
        when(deviceService.queryDevicesAmong(machineIds, deviceFilterCriteria, cursorPaginationCriteria, "host", sortInput))
                .thenReturn(assignedDevices);
        when(graphQLDeviceMapper.toDeviceConnection(assignedDevices)).thenReturn(deviceConnection);

        // execution
        CountedGenericConnection<GenericEdge<Machine>> returned = osUpdatePolicyDataFetcher.assignedDevices(
                dgsDataFetchingEnvironment, deviceFilterInput, null, null, 10, "cursor-2", "host", sortInput);

        // verifications
        assertThat(returned).isSameAs(deviceConnection);
    }

    @Test
    void assignedDeviceFilters_policy_optionsCountedAmongItsDevicesWithTheFilterAndSearchAsked() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2");
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().machineIds(machineIds).build();
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().organizationIds(List.of("org-1")).build();
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        DeviceFilters deviceFilters = DeviceFilters.builder().filteredCount(1).build();
        when(dgsDataFetchingEnvironment.getSource()).thenReturn(osUpdatePolicyResponse);
        when(graphQLDeviceMapper.toDeviceFilterCriteria(deviceFilterInput)).thenReturn(deviceFilterCriteria);
        when(deviceService.getDeviceFiltersAmong(machineIds, deviceFilterCriteria, "host")).thenReturn(deviceFilters);

        // execution
        DeviceFilters returned = osUpdatePolicyDataFetcher.assignedDeviceFilters(
                dgsDataFetchingEnvironment, deviceFilterInput, "host");

        // verifications
        assertThat(returned).isSameAs(deviceFilters);
    }

    @Test
    void osUpdatePolicyDeviceCounts_organizations_countsTheServiceReturnsForThem() {
        // setup
        List<String> organizationIds = List.of("org-1");
        OsUpdatePolicyDeviceCounts deviceCounts = OsUpdatePolicyDeviceCounts.builder().deviceCount(40).build();
        when(osUpdatePolicyService.countDevices(organizationIds)).thenReturn(deviceCounts);

        // execution
        OsUpdatePolicyDeviceCounts returned = osUpdatePolicyDataFetcher.osUpdatePolicyDeviceCounts(organizationIds);

        // verifications
        assertThat(returned).isSameAs(deviceCounts);
    }

    @Test
    void createOsUpdatePolicy_noAllAssignableDevices_inputPassedAsItIsWithNoCriteria() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse created = dataFetcher.createOsUpdatePolicy(osUpdatePolicyInput, null);

        // verifications
        assertThat(created).isSameAs(osUpdatePolicyResponse);
    }

    @Test
    void createOsUpdatePolicy_allAssignableDevices_mappedAsTheDeviceFilterAndPassedWithTheInput() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().organizationIds(List.of("org-1")).build();
        OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices = OsUpdatePolicyAllAssignableDevicesInput.builder()
                .filter(deviceFilterInput).search("host")
                .build();
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        OsUpdatePolicyAllAssignableDevicesCriteria expectedCriteria = OsUpdatePolicyAllAssignableDevicesCriteria.builder()
                .deviceFilterCriteria(deviceFilterCriteria).search("host")
                .build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.createPolicy(osUpdatePolicyInput, expectedCriteria)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse created = dataFetcher.createOsUpdatePolicy(osUpdatePolicyInput, allAssignableDevices);

        // verifications
        assertThat(created).isSameAs(osUpdatePolicyResponse);
    }

    @Test
    void createOsUpdatePolicy_allAssignableDevicesWithAnMdmStateFilter_refusedAsTheListDoesAndNothingSaved() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().mdmStatuses(List.of("MANAGED")).build();
        OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices =
                OsUpdatePolicyAllAssignableDevicesInput.builder().filter(deviceFilterInput).build();

        // execution, verifications
        assertThatThrownBy(() -> dataFetcher.createOsUpdatePolicy(osUpdatePolicyInput, allAssignableDevices))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MDM or disk encryption state");
        assertThatThrownBy(() -> dataFetcher.osUpdatePolicyAssignableDevices(
                deviceFilterInput, 20, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MDM or disk encryption state");
        verify(osUpdatePolicyService, never()).createPolicy(any(), any());
    }

    @Test
    void updateOsUpdatePolicy_noAllAssignableDevices_inputPassedAsItIsWithNoCriteria() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.updatePolicy("policy-1", osUpdatePolicyInput, null)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse updated = dataFetcher.updateOsUpdatePolicy("policy-1", osUpdatePolicyInput, null);

        // verifications
        assertThat(updated).isSameAs(osUpdatePolicyResponse);
    }

    @Test
    void updateOsUpdatePolicy_allAssignableDevices_mappedAsTheDeviceFilterAndPassedWithTheIdAndInput() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices =
                OsUpdatePolicyAllAssignableDevicesInput.builder().search("host").build();
        DeviceFilterCriteria noDeviceFilter = DeviceFilterCriteria.builder().build();
        OsUpdatePolicyAllAssignableDevicesCriteria expectedCriteria = OsUpdatePolicyAllAssignableDevicesCriteria.builder()
                .deviceFilterCriteria(noDeviceFilter).search("host")
                .build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.updatePolicy("policy-1", osUpdatePolicyInput, expectedCriteria))
                .thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse updated =
                dataFetcher.updateOsUpdatePolicy("policy-1", osUpdatePolicyInput, allAssignableDevices);

        // verifications
        assertThat(updated).isSameAs(osUpdatePolicyResponse);
    }

    @Test
    void osUpdatePolicyTurnOnPreview_organizations_previewOfTheServiceForThem() {
        // setup
        OsUpdatePolicyTurnOnPreviewResponse previewOfTheService = new OsUpdatePolicyTurnOnPreviewResponse();
        when(osUpdatePolicyService.previewTurnOnForAll(ORGANIZATION_IDS)).thenReturn(previewOfTheService);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse returned =
                osUpdatePolicyDataFetcher.osUpdatePolicyTurnOnPreview(ORGANIZATION_IDS);

        // verifications
        assertThat(returned).isSameAs(previewOfTheService);
    }

    @Test
    void turnOnOsUpdatePolicies_organizations_policiesTheServiceTurnedOnForThem() {
        // setup
        OsUpdatePolicyResponse joinedPolicy = OsUpdatePolicyResponse.builder().id("policy-1").build();
        List<OsUpdatePolicyResponse> joinedPolicies = List.of(joinedPolicy);
        when(osUpdatePolicyService.turnOnForAll(ORGANIZATION_IDS)).thenReturn(joinedPolicies);

        // execution
        List<OsUpdatePolicyResponse> returned = osUpdatePolicyDataFetcher.turnOnOsUpdatePolicies(ORGANIZATION_IDS);

        // verifications
        assertThat(returned).isSameAs(joinedPolicies);
    }

    @Test
    void addedDevices_targetWithADeviceNoLongerInTheTenant_itsOtherDevicesInTheOrderAdded() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-deleted", "machine-3");
        OsUpdatePolicyTurnOnTargetResponse target =
                OsUpdatePolicyTurnOnTargetResponse.builder().addedMachineIds(addedMachineIds).build();
        Machine firstMachine = machine("machine-1");
        Machine thirdMachine = machine("machine-3");
        List<Machine> loadedMachines = Arrays.asList(firstMachine, null, thirdMachine);
        doReturn(target).when(dgsDataFetchingEnvironment).getSource();
        doReturn(machineDataLoader).when(dgsDataFetchingEnvironment).getDataLoader(MACHINE_DATA_LOADER);
        when(machineDataLoader.loadMany(addedMachineIds)).thenReturn(CompletableFuture.completedFuture(loadedMachines));

        // execution
        CompletableFuture<List<Machine>> addedDevices =
                osUpdatePolicyDataFetcher.addedDevices(dgsDataFetchingEnvironment);

        // verifications
        assertThat(addedDevices).isCompletedWithValue(List.of(firstMachine, thirdMachine));
    }

    @Test
    void leftOutMachine_leftOutDevice_loadedByItsMachineId() {
        // setup
        OsUpdatePolicyTurnOnLeftOutDeviceResponse leftOutDevice =
                OsUpdatePolicyTurnOnLeftOutDeviceResponse.builder().machineId(MACHINE_ID).build();
        Machine machine = machine(MACHINE_ID);
        doReturn(leftOutDevice).when(dgsDataFetchingEnvironment).getSource();
        doReturn(machineDataLoader).when(dgsDataFetchingEnvironment).getDataLoader(MACHINE_DATA_LOADER);
        when(machineDataLoader.load(MACHINE_ID)).thenReturn(CompletableFuture.completedFuture(machine));

        // execution
        CompletableFuture<Machine> found = osUpdatePolicyDataFetcher.leftOutMachine(dgsDataFetchingEnvironment);

        // verifications
        assertThat(found).isCompletedWithValue(machine);
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }

    // The mapper itself decides what Add All Devices is mapped to and what it refuses.
    private OsUpdatePolicyDataFetcher dataFetcherWithTheDeviceMapper() {
        GraphQLDeviceMapper deviceMapper = new GraphQLDeviceMapper();
        return new OsUpdatePolicyDataFetcher(osUpdatePolicyService, deviceMapper, deviceService);
    }
}
