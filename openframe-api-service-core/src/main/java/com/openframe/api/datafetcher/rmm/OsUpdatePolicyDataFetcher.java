package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.DeviceOsUpdatePolicyDataLoader;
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
import com.openframe.data.document.device.Machine;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;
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
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public List<OsUpdatePolicyResponse> osUpdatePolicies(@InputArgument OsUpdatePolicyFilterInput filter,
                                                         @InputArgument SortInput sort) {
        return osUpdatePolicyService.listPolicies(filter, sort);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdatePolicyFilters osUpdatePolicyFilters(@InputArgument OsUpdatePolicyFilterInput filter) {
        return osUpdatePolicyService.getPolicyFilters(filter);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdatePolicyResponse osUpdatePolicy(@InputArgument String id) {
        return osUpdatePolicyService.findPolicy(id).orElse(null);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdatePolicyResponse deviceOsUpdatePolicy(@InputArgument String machineId) {
        return osUpdatePolicyService.findPolicyOfDevice(machineId);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public CountedGenericConnection<GenericEdge<Machine>> osUpdatePolicyAssignableDevices(
            @InputArgument DeviceFilterInput filter,
            @InputArgument Integer first, @InputArgument String after,
            @InputArgument Integer last, @InputArgument String before,
            @InputArgument String search, @InputArgument SortInput sort,
            @InputArgument boolean withDevicesOfOtherPolicies, @InputArgument String policyId) {
        OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope =
                toAssignableDevicesScope(withDevicesOfOtherPolicies, policyId);
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        ConnectionArgs connectionArgs = ConnectionArgs.builder()
                .first(first).after(after).last(last).before(before)
                .build();
        CursorPaginationCriteria cursorPaginationCriteria = graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> assignableDevices = osUpdatePolicyService.queryAssignableDevices(
                osUpdatePolicyAssignableDevicesScope, deviceFilterCriteria, cursorPaginationCriteria, search, sort);
        return graphQLDeviceMapper.toDeviceConnection(assignableDevices);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public DeviceFilters osUpdatePolicyAssignableDeviceFilters(@InputArgument DeviceFilterInput filter,
                                                               @InputArgument String search,
                                                               @InputArgument boolean withDevicesOfOtherPolicies,
                                                               @InputArgument String policyId) {
        OsUpdatePolicyAssignableDevicesScope osUpdatePolicyAssignableDevicesScope =
                toAssignableDevicesScope(withDevicesOfOtherPolicies, policyId);
        DeviceFilterCriteria deviceFilterCriteria = graphQLDeviceMapper.toDeviceFilterCriteria(filter);
        return osUpdatePolicyService.getAssignableDeviceFilters(
                osUpdatePolicyAssignableDevicesScope, deviceFilterCriteria, search);
    }

    private static OsUpdatePolicyAssignableDevicesScope toAssignableDevicesScope(boolean withDevicesOfOtherPolicies,
                                                                                 String policyId) {
        return OsUpdatePolicyAssignableDevicesScope.builder()
                .withDevicesOfOtherPolicies(withDevicesOfOtherPolicies)
                .osUpdatePolicyId(policyId)
                .build();
    }

    @DgsData(parentType = "Machine", field = "osUpdatePolicy")
    public CompletableFuture<OsUpdatePolicyResponse> osUpdatePolicyOfMachine(DgsDataFetchingEnvironment dfe) {
        Machine machine = dfe.getSource();
        DataLoader<String, OsUpdatePolicyResponse> deviceOsUpdatePolicyDataLoader =
                dfe.getDataLoader(DeviceOsUpdatePolicyDataLoader.NAME);
        return deviceOsUpdatePolicyDataLoader.load(machine.getMachineId());
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdatePolicyDeviceCounts osUpdatePolicyDeviceCounts(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.countDevices(organizationIds);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public OsUpdatePolicyTurnOnPreviewResponse osUpdatePolicyTurnOnPreview(
            @InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.previewTurnOnForAll(organizationIds);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public List<OsUpdatePolicyResponse> turnOnOsUpdatePolicies(@InputArgument List<String> organizationIds) {
        return osUpdatePolicyService.turnOnForAll(organizationIds);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdatePolicyResponse createOsUpdatePolicy(
            @InputArgument OsUpdatePolicyInput input,
            @InputArgument OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices) {
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                graphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(allAssignableDevices);
        return osUpdatePolicyService.createPolicy(input, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdatePolicyResponse updateOsUpdatePolicy(
            @InputArgument String id,
            @InputArgument OsUpdatePolicyInput input,
            @InputArgument OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices) {
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                graphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(allAssignableDevices);
        return osUpdatePolicyService.updatePolicy(id, input, osUpdatePolicyAllAssignableDevicesCriteria);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdatePolicyResponse addDevicesToOsUpdatePolicy(@InputArgument String id,
                                                             @InputArgument List<String> machineIds,
                                                             @InputArgument boolean moveDevices) {
        return osUpdatePolicyService.addDevices(id, machineIds, moveDevices);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
    public OsUpdatePolicyResponse removeDevicesFromOsUpdatePolicy(@InputArgument String id,
                                                                  @InputArgument List<String> machineIds) {
        return osUpdatePolicyService.removeDevices(id, machineIds);
    }

    @DgsMutation
    @RequiresPermission(Permissions.SOFTWARE_MANAGE)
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

    @DgsData(parentType = "OsUpdateNotManageableDevice", field = "machine")
    public CompletableFuture<Machine> notManageableDeviceMachine(DgsDataFetchingEnvironment dfe) {
        OsUpdateNotManageableDeviceResponse device = dfe.getSource();
        DataLoader<String, Machine> machineDataLoader = dfe.getDataLoader(MACHINE_DATA_LOADER);
        return machineDataLoader.load(device.getMachineId());
    }

    @DgsData(parentType = "OsUpdatePolicyTurnOnTarget", field = "addedDevices")
    public CountedGenericConnection<GenericEdge<Machine>> addedDevices(DgsDataFetchingEnvironment dfe,
                                                                       @InputArgument Integer first,
                                                                       @InputArgument String after) {
        OsUpdatePolicyTurnOnTargetResponse target = dfe.getSource();
        ConnectionArgs connectionArgs = ConnectionArgs.builder().first(first).after(after).build();
        CursorPaginationCriteria cursorPaginationCriteria =
                graphQLDeviceMapper.toCursorPaginationCriteria(connectionArgs);
        CountedGenericQueryResult<Machine> addedDevices = deviceService.queryDevicesAmong(
                target.getAddedMachineIds(), null, cursorPaginationCriteria, null, null);
        return graphQLDeviceMapper.toDeviceConnection(addedDevices);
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
}
