package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilterInput;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.data.document.device.Machine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyDataFetcherTest {

    @Mock private OsUpdatePolicyService osUpdatePolicyService;
    @Mock private GraphQLDeviceMapper graphQLDeviceMapper;
    @Mock private DeviceService deviceService;
    @Mock private DgsDataFetchingEnvironment dgsDataFetchingEnvironment;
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
    void createOsUpdatePolicy_input_passedToTheServiceAsItIs() {
        // setup
        OsUpdatePolicyInput osUpdatePolicyInput = OsUpdatePolicyInput.builder().name("Servers").build();
        OsUpdatePolicyResponse osUpdatePolicyResponse = OsUpdatePolicyResponse.builder().id("policy-1").build();
        when(osUpdatePolicyService.createPolicy(osUpdatePolicyInput)).thenReturn(osUpdatePolicyResponse);

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyDataFetcher.createOsUpdatePolicy(osUpdatePolicyInput);

        // verifications
        assertThat(created).isSameAs(osUpdatePolicyResponse);
    }
}
