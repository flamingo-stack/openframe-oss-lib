package com.openframe.api.mapper;

import com.openframe.api.dto.AvailableDeviceEdge;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.device.*;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DirectorySource;
import com.openframe.data.document.device.DirectoryUserLink;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.device.chocolatey.ChocolateyAdminOption;
import com.openframe.data.document.device.chocolatey.ChocolateyDecision;
import com.openframe.data.document.device.chocolatey.ChocolateyStatus;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class GraphQLDeviceMapper {

    private static final List<ChocolateyAdminOption> CHOCOLATEY_ADMIN_OPTIONS =
            List.of(ChocolateyAdminOption.DONT_TOUCH, ChocolateyAdminOption.ADMIN_FIXES);

    public DeviceFilterCriteria toDeviceFilterCriteria(DeviceFilterInput input) {
        if (input == null) {
            return DeviceFilterCriteria.builder().build();
        }
        return DeviceFilterCriteria.builder()
                .statuses(input.getStatuses())
                .connectivity(input.getConnectivity())
                .clientOutdated(input.getClientOutdated())
                .deviceTypes(input.getDeviceTypes())
                .osTypes(input.getOsTypes())
                .organizationIds(input.getOrganizationIds())
                .tagKeys(input.getTagKeys())
                .tagValues(input.getTagValues())
                .directorySources(input.getDirectorySources())
                .userLinks(input.getUserLinks())
                .mdmStatuses(input.getMdmStatuses())
                .diskEncryptionStates(input.getDiskEncryptionStates())
                .build();
    }

    public DeviceFilterCriteria toDeviceFilterCriteria(DeviceFilterInput input,
                                                       Collection<PackageManagerType> manageableByPackageManagers) {
        DeviceFilterCriteria criteria = toDeviceFilterCriteria(input);
        criteria.setManageableByPackageManagers(manageableByPackageManagers);
        return criteria;
    }

    // Null = Add All Devices is not asked for.
    public OsUpdatePolicyAllAssignableDevicesCriteria toOsUpdatePolicyAllAssignableDevicesCriteria(
            OsUpdatePolicyAllAssignableDevicesInput osUpdatePolicyAllAssignableDevicesInput) {
        if (osUpdatePolicyAllAssignableDevicesInput == null) {
            return null;
        }
        DeviceFilterInput deviceFilterInput = osUpdatePolicyAllAssignableDevicesInput.getFilter();
        DeviceFilterCriteria deviceFilterCriteria = toDeviceFilterCriteria(deviceFilterInput);
        String search = osUpdatePolicyAllAssignableDevicesInput.getSearch();
        return OsUpdatePolicyAllAssignableDevicesCriteria.builder()
                .deviceFilterCriteria(deviceFilterCriteria)
                .search(search)
                .build();
    }

    public MachinePackageManagersResponse toPackageManagers(Machine machine) {
        Map<PackageManagerType, PackageManagerState> reported = machine.getPackageManagers();
        MachineChocolatey chocolatey = machine.getChocolatey();
        if (reported == null && chocolatey == null) {
            return null;
        }
        Map<PackageManagerType, PackageManagerState> states = reported != null ? reported : Map.of();
        return MachinePackageManagersResponse.builder()
                .brew(states.get(PackageManagerType.BREW))
                .winget(states.get(PackageManagerType.WINGET))
                .choco(states.get(PackageManagerType.CHOCO))
                .chocolatey(toChocolatey(chocolatey, machine.getChocolateyDecision()))
                .build();
    }

    private static MachineChocolateyResponse toChocolatey(MachineChocolatey chocolatey, ChocolateyDecision decision) {
        if (chocolatey == null) {
            return null;
        }
        ChocolateyStatus status = chocolatey.getStatus();
        List<ChocolateyAdminOption> options = status == ChocolateyStatus.ACTION_REQUIRED
                ? CHOCOLATEY_ADMIN_OPTIONS : List.of();
        return MachineChocolateyResponse.builder()
                .version(chocolatey.getVersion())
                .edition(chocolatey.getEdition())
                .ours(chocolatey.isOurs())
                .status(status)
                .reason(chocolatey.getReason())
                .options(options)
                .decision(decision != null ? decision.getOption() : null)
                .build();
    }

    // Only an external directory integration writes these, so a machine it never wrote (every machine in OSS) reads as
    // having no directory: [] and NONE, which the schema declares non-null
    public List<DirectorySource> toDirectorySources(Machine machine) {
        List<DirectorySource> sources = machine.getDirectorySources();
        return sources != null ? sources : List.of();
    }

    public DirectoryUserLink toDirectoryUserLink(Machine machine) {
        DirectoryUserLink link = machine.getDirectoryUserLink();
        return link != null ? link : DirectoryUserLink.NONE;
    }

    public List<String> toDirectoryUserIds(Machine machine) {
        List<String> userIds = machine.getDirectoryUserIds();
        return userIds != null ? userIds : List.of();
    }

    public DeviceEnrollmentResponse toEnrollment(Machine machine, List<ToolConnection> toolConnections) {
        Instant connectedAt = machine.getFirstConnectedAt();
        Instant inventoryConnectedAt = fleetInventoryConnectedAt(toolConnections);
        return DeviceEnrollmentResponse.builder()
                .registeredAt(machine.getRegisteredAt())
                .connectedAt(connectedAt)
                .inventoryConnectedAt(inventoryConnectedAt)
                .ready(machine.getStatus() != DeviceStatus.PENDING)
                .build();
    }

    private static Instant fleetInventoryConnectedAt(List<ToolConnection> toolConnections) {
        if (toolConnections == null) {
            return null;
        }
        return toolConnections.stream()
                .filter(connection -> connection.getToolType() == ToolType.FLEET_MDM)
                .filter(connection -> connection.getStatus() == ConnectionStatus.CONNECTED)
                .filter(connection -> StringUtils.isNumeric(connection.getAgentToolId()))
                .map(ToolConnection::getConnectedAt)
                .findFirst()
                .orElse(null);
    }

    public CursorPaginationCriteria toCursorPaginationCriteria(ConnectionArgs args) {
        return CursorPaginationCriteria.fromConnectionArgs(args);
    }

    public CountedGenericConnection<GenericEdge<Machine>> toDeviceConnection(CountedGenericQueryResult<Machine> result) {
        List<GenericEdge<Machine>> edges = result.getItems().stream()
                .map(machine -> GenericEdge.<Machine>builder()
                        .node(machine)
                        .cursor(CursorCodec.encode(machine.getId()))
                        .build())
                .collect(Collectors.toList());
        return CountedGenericConnection.<GenericEdge<Machine>>builder()
                .edges(edges)
                .pageInfo(result.getPageInfo())
                .filteredCount(result.getFilteredCount())
                .build();
    }

    public CountedGenericConnection<AvailableDeviceEdge> toAvailableDeviceConnection(
            CountedGenericQueryResult<Machine> result, Set<String> assignedMachineIds) {
        List<AvailableDeviceEdge> edges = result.getItems().stream()
                .map(machine -> {
                    boolean assigned = assignedMachineIds.contains(machine.getMachineId());
                    return new AvailableDeviceEdge(machine, availableCursor(machine, assigned), assigned);
                })
                .collect(Collectors.toList());

        PageInfo base = result.getPageInfo();
        PageInfo pageInfo = PageInfo.builder()
                .hasNextPage(base != null && base.isHasNextPage())
                .hasPreviousPage(base != null && base.isHasPreviousPage())
                .startCursor(base == null ? null : base.getStartCursor())
                .endCursor(base == null ? null : base.getEndCursor())
                .build();

        return CountedGenericConnection.<AvailableDeviceEdge>builder()
                .edges(edges)
                .pageInfo(pageInfo)
                .filteredCount(result.getFilteredCount())
                .build();
    }

    private static String availableCursor(Machine machine, boolean assigned) {
        // Must match CustomMachineRepositoryImpl.bucketAddFieldsStage: bucket = (assigned ? 0 : 2) + (online ? 0 : 1).
        boolean online = machine.getTelemetryStatus() == TelemetryStatus.ONLINE;
        int bucket = (assigned ? 0 : 2) + (online ? 0 : 1);
        return CursorCodec.encode(bucket + "|" + machine.getId());
    }
}
