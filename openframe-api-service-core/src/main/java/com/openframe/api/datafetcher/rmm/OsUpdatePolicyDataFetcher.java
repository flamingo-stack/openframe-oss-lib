package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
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
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyDataFetcher {

    private static final String MACHINE_DATA_LOADER = "machineDataLoader";

    private final OsUpdatePolicyService osUpdatePolicyService;
    private final GraphQLDeviceMapper graphQLDeviceMapper;
    private final DeviceService deviceService;

    @DgsQuery
    public List<OsUpdatePolicyResponse> osUpdatePolicies() {
        return osUpdatePolicyService.listPolicies();
    }

    @DgsQuery
    public OsUpdatePolicyResponse osUpdatePolicy(@InputArgument String id) {
        return osUpdatePolicyService.getPolicy(id);
    }

    @DgsQuery
    public OsUpdatePolicyResponse deviceOsUpdatePolicy(@InputArgument String machineId) {
        return osUpdatePolicyService.findPolicyOfDevice(machineId);
    }

    @DgsQuery
    public CountedGenericConnection<GenericEdge<Machine>> osUpdatePolicyAssignableDevices(
            @InputArgument DeviceFilterInput filter,
            @InputArgument Integer first, @InputArgument String after,
            @InputArgument Integer last, @InputArgument String before,
            @InputArgument String search, @InputArgument SortInput sort) {
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        ConnectionArgs connectionArgs = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria cursorPaginationCriteria = graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> assignableDevices = osUpdatePolicyService.queryAssignableDevices(
                deviceFilterCriteria, cursorPaginationCriteria, search, sort);
        return graphQLDeviceMapper.toDeviceConnection(assignableDevices);
    }

    @DgsQuery
    public DeviceFilters osUpdatePolicyAssignableDeviceFilters(@InputArgument DeviceFilterInput filter,
                                                               @InputArgument String search) {
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        return osUpdatePolicyService.getAssignableDeviceFilters(deviceFilterCriteria, search);
    }

    @DgsQuery
    public OsUpdatePolicyDeviceCounts osUpdatePolicyDeviceCounts(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.countDevices(organizationIds);
    }

    @DgsQuery
    public OsUpdatePolicyTurnOnPreviewResponse osUpdatePolicyTurnOnPreview(
            @InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.previewTurnOnForAll(organizationIds);
    }

    @DgsMutation
    public List<OsUpdatePolicyResponse> turnOnOsUpdatePolicies(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.turnOnForAll(organizationIds);
    }

    @DgsMutation
    public OsUpdatePolicyResponse createOsUpdatePolicy(
            @InputArgument OsUpdatePolicyInput input,
            @InputArgument OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices) {
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                graphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(allAssignableDevices);
        return osUpdatePolicyService.createPolicy(input, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    @DgsMutation
    public OsUpdatePolicyResponse updateOsUpdatePolicy(
            @InputArgument String id,
            @InputArgument OsUpdatePolicyInput input,
            @InputArgument OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices) {
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                graphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(allAssignableDevices);
        return osUpdatePolicyService.updatePolicy(id, input, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    @DgsMutation
    public String deleteOsUpdatePolicy(@InputArgument String id) {
        osUpdatePolicyService.deletePolicy(id);
        return id;
    }

    @DgsData(parentType = "OsUpdatePolicy", field = "assignedDevices")
    public CountedGenericConnection<GenericEdge<Machine>> assignedDevices(
            DgsDataFetchingEnvironment dgsDataFetchingEnvironment,
            @InputArgument DeviceFilterInput filter,
            @InputArgument Integer first, @InputArgument String after,
            @InputArgument Integer last, @InputArgument String before,
            @InputArgument String search, @InputArgument SortInput sort) {
        OsUpdatePolicyResponse osUpdatePolicyResponse = dgsDataFetchingEnvironment.getSource();
        List<String> machineIds = osUpdatePolicyResponse.getMachineIds();
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        ConnectionArgs connectionArgs = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria cursorPaginationCriteria = graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> assignedDevices = deviceService.queryDevicesAmong(
                machineIds, deviceFilterCriteria, cursorPaginationCriteria, search, sort);
        return graphQLDeviceMapper.toDeviceConnection(assignedDevices);
    }

    @DgsData(parentType = "OsUpdatePolicy", field = "assignedDeviceFilters")
    public DeviceFilters assignedDeviceFilters(DgsDataFetchingEnvironment dgsDataFetchingEnvironment,
                                               @InputArgument DeviceFilterInput filter,
                                               @InputArgument String search) {
        OsUpdatePolicyResponse osUpdatePolicyResponse = dgsDataFetchingEnvironment.getSource();
        List<String> machineIds = osUpdatePolicyResponse.getMachineIds();
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        return deviceService.getDeviceFiltersAmong(machineIds, deviceFilterCriteria, search);
    }

    // A device that is no longer in the tenant is left out.
    @DgsData(parentType = "OsUpdatePolicyTurnOnTarget", field = "addedDevices")
    public CompletableFuture<List<Machine>> addedDevices(DgsDataFetchingEnvironment dgsDataFetchingEnvironment) {
        OsUpdatePolicyTurnOnTargetResponse osUpdatePolicyTurnOnTargetResponse = dgsDataFetchingEnvironment.getSource();
        List<String> addedMachineIds = osUpdatePolicyTurnOnTargetResponse.getAddedMachineIds();
        DataLoader<String, Machine> machineDataLoader = dgsDataFetchingEnvironment.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.loadMany(addedMachineIds)
                .thenApply(this::selectExisting);
    }

    @DgsData(parentType = "OsUpdatePolicyTurnOnLeftOutDevice", field = "machine")
    public CompletableFuture<Machine> leftOutMachine(DgsDataFetchingEnvironment dgsDataFetchingEnvironment) {
        OsUpdatePolicyTurnOnLeftOutDeviceResponse osUpdatePolicyTurnOnLeftOutDeviceResponse =
                dgsDataFetchingEnvironment.getSource();
        DataLoader<String, Machine> machineDataLoader = dgsDataFetchingEnvironment.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.load(osUpdatePolicyTurnOnLeftOutDeviceResponse.getMachineId());
    }

    private List<Machine> selectExisting(List<Machine> machines) {
        return machines.stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
