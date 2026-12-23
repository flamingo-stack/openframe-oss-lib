package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateNotManageableDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAssignableDevicesScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTargetResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.Machine;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyDataFetcherTest {

    private static final List<String> ORGANIZATION_IDS = List.of("org-1");

    @Mock private OsUpdatePolicyService osUpdatePolicyService;
    @Mock private GraphQLDeviceMapper graphQLDeviceMapper;
    @Mock private DeviceService deviceService;
    @Mock private DgsDataFetchingEnvironment dgsDataFetchingEnvironment;
    @Mock private DataLoader<String, Machine> machineDataLoader;
    @Mock private DataLoader<String, OsUpdatePolicyResponse> deviceOsUpdatePolicyDataLoader;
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
        OsUpdatePolicyAssignableDevicesScope expectedScope = OsUpdatePolicyAssignableDevicesScope.builder()
                .withDevicesOfOtherPolicies(true)
                .osUpdatePolicyId("policy-1")
                .build();
        when(osUpdatePolicyService.queryAssignableDevices(
                expectedScope, deviceFilterCriteria, cursorPaginationCriteria, "host", sortInput))
                .thenReturn(assignableDevices);
        when(graphQLDeviceMapper.toDeviceConnection(assignableDevices)).thenReturn(deviceConnection);

        // execution
        CountedGenericConnection<GenericEdge<Machine>> returned = osUpdatePolicyDataFetcher
                .osUpdatePolicyAssignableDevices(
                        deviceFilterInput, 20, "cursor-1", null, null, "host", sortInput, true, "policy-1");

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
        OsUpdatePolicyAssignableDevicesScope expectedScope = OsUpdatePolicyAssignableDevicesScope.builder()
                .withDevicesOfOtherPolicies(true)
                .osUpdatePolicyId("policy-1")
                .build();
        when(osUpdatePolicyService.getAssignableDeviceFilters(expectedScope, deviceFilterCriteria, "host"))
                .thenReturn(deviceFilters);

        // execution
        DeviceFilters returned =
                osUpdatePolicyDataFetcher.osUpdatePolicyAssignableDeviceFilters(
                        deviceFilterInput, "host", true, "policy-1");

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
    void notManageableDeviceMachine_device_machineOfTheMachineLoaderByItsMachineId() {
        // setup
        OsUpdateNotManageableDeviceResponse device = OsUpdateNotManageableDeviceResponse.builder()
                .machineId("machine-1").reasons(List.of("WSUS")).build();
        Machine machine = new Machine();
        when(dgsDataFetchingEnvironment.getSource()).thenReturn(device);
        when(dgsDataFetchingEnvironment.<String, Machine>getDataLoader("machineDataLoader"))
                .thenReturn(machineDataLoader);
        when(machineDataLoader.load("machine-1")).thenReturn(CompletableFuture.completedFuture(machine));

        // execution
        CompletableFuture<Machine> found = osUpdatePolicyDataFetcher.notManageableDeviceMachine(dgsDataFetchingEnvironment);

        // verifications
        assertThat(found).isCompletedWithValue(machine);
    }

    @Test
    void addedDevices_target_itsAddedDevicesPagedAsDevices() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-2", "machine-3");
        OsUpdatePolicyTurnOnTargetResponse target = OsUpdatePolicyTurnOnTargetResponse.builder()
                .addedDeviceCount(3)
                .addedMachineIds(addedMachineIds)
                .build();
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(2).after("cursor-1").build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(2).build();
        CountedGenericQueryResult<Machine> addedDevices = CountedGenericQueryResult.<Machine>builder().build();
        CountedGenericConnection<GenericEdge<Machine>> deviceConnection =
                CountedGenericConnection.<GenericEdge<Machine>>builder().edges(List.of()).build();
        when(dgsDataFetchingEnvironment.getSource()).thenReturn(target);
        when(graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs)).thenReturn(cursorPaginationCriteria);
        when(deviceService.queryDevicesAmong(addedMachineIds, null, cursorPaginationCriteria, null, null))
                .thenReturn(addedDevices);
        when(graphQLDeviceMapper.toDeviceConnection(addedDevices)).thenReturn(deviceConnection);

        // execution
        CountedGenericConnection<GenericEdge<Machine>> returned =
                osUpdatePolicyDataFetcher.addedDevices(dgsDataFetchingEnvironment, 2, "cursor-1");

        // verifications
        assertThat(returned).isSameAs(deviceConnection);
    }

    @Test
    void osUpdatePolicies_filterAndSort_policiesTheServiceListsForThem() {
        // setup
        OsUpdatePolicyFilterInput filter =
                OsUpdatePolicyFilterInput.builder().organizationIds(List.of("org-1")).build();
        SortInput sort = SortInput.builder().field("deviceCount").build();
        List<OsUpdatePolicyResponse> policies = List.of(OsUpdatePolicyResponse.builder().id("policy-1").build());
        when(osUpdatePolicyService.listPolicies(filter, sort)).thenReturn(policies);

        // execution
        List<OsUpdatePolicyResponse> returned = osUpdatePolicyDataFetcher.osUpdatePolicies(filter, sort);

        // verifications
        assertThat(returned).isSameAs(policies);
    }

    @Test
    void osUpdatePolicyFilters_filter_optionsTheServiceCountsForIt() {
        // setup
        OsUpdatePolicyFilterInput filter =
                OsUpdatePolicyFilterInput.builder().organizationIds(List.of("org-1")).build();
        OsUpdatePolicyFilters filters = OsUpdatePolicyFilters.builder().filteredCount(1).build();
        when(osUpdatePolicyService.getPolicyFilters(filter)).thenReturn(filters);

        // execution
        OsUpdatePolicyFilters returned = osUpdatePolicyDataFetcher.osUpdatePolicyFilters(filter);

        // verifications
        assertThat(returned).isSameAs(filters);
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
    void createOsUpdatePolicy_allAssignableDevicesWithAnMdmStateFilter_mappedAsTheDeviceFilterAndPassed() {
        // setup
        OsUpdatePolicyDataFetcher dataFetcher = dataFetcherWithTheDeviceMapper();
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        DeviceFilterInput deviceFilterInput = DeviceFilterInput.builder().mdmStatuses(List.of(DeviceMdmStatus.LOCKED)).build();
        OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices =
                OsUpdatePolicyAllAssignableDevicesInput.builder().filter(deviceFilterInput).build();
        DeviceFilterCriteria deviceFilterCriteria =
                DeviceFilterCriteria.builder().mdmStatuses(List.of(DeviceMdmStatus.LOCKED)).build();
        OsUpdatePolicyAllAssignableDevicesCriteria expectedCriteria = OsUpdatePolicyAllAssignableDevicesCriteria.builder()
                .deviceFilterCriteria(deviceFilterCriteria)
                .build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.createPolicy(osUpdatePolicyInput, expectedCriteria)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse created = dataFetcher.createOsUpdatePolicy(osUpdatePolicyInput, allAssignableDevices);

        // verifications
        assertThat(created).isSameAs(osUpdatePolicyResponse);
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
    void addDevicesToOsUpdatePolicy_idAndDevices_policyTheServiceAddedThemTo() {
        // setup
        List<String> machineIds = List.of("machine-1");
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.addDevices("policy-1", machineIds, true)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse updated =
                osUpdatePolicyDataFetcher.addDevicesToOsUpdatePolicy("policy-1", machineIds, true);

        // verifications
        assertThat(updated).isSameAs(osUpdatePolicyResponse);
    }

    @Test
    void removeDevicesFromOsUpdatePolicy_idAndDevices_policyTheServiceRemovedThemFrom() {
        // setup
        List<String> machineIds = List.of("machine-1");
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.removeDevices("policy-1", machineIds)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse updated =
                osUpdatePolicyDataFetcher.removeDevicesFromOsUpdatePolicy("policy-1", machineIds);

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

    // The mapper itself decides what Add All Devices is mapped to and what it refuses.
    private OsUpdatePolicyDataFetcher dataFetcherWithTheDeviceMapper() {
        GraphQLDeviceMapper deviceMapper = new GraphQLDeviceMapper();
        return new OsUpdatePolicyDataFetcher(osUpdatePolicyService, deviceMapper, deviceService);
    }

    @Test
    void osUpdatePolicyOfMachine_device_policyOfTheLoaderByItsMachineId() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        doReturn(machine).when(dgsDataFetchingEnvironment).getSource();
        doReturn(deviceOsUpdatePolicyDataLoader)
                .when(dgsDataFetchingEnvironment).getDataLoader("deviceOsUpdatePolicyDataLoader");
        when(deviceOsUpdatePolicyDataLoader.load("machine-1"))
                .thenReturn(CompletableFuture.completedFuture(osUpdatePolicyResponse));

        // execution
        CompletableFuture<OsUpdatePolicyResponse> found =
                osUpdatePolicyDataFetcher.osUpdatePolicyOfMachine(dgsDataFetchingEnvironment);

        // verifications
        assertThat(found).isCompletedWithValue(osUpdatePolicyResponse);
    }
}
