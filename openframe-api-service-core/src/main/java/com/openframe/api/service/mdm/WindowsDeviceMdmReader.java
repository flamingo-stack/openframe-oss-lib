package com.openframe.api.service.mdm;

import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceProfile;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.Host;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

import static org.apache.commons.lang3.math.NumberUtils.toLong;
import static org.springframework.util.StringUtils.hasText;

/** Shows the PC's enrollment and the configuration profiles it received. */
@Slf4j
@Component
@RequiredArgsConstructor
public class WindowsDeviceMdmReader {

    private static final String FLEET_ENROLLMENT_ON_PREFIX = "On";
    private static final String FLEET_ENROLLMENT_PENDING = "Pending";
    private static final String FLEET_ENROLLMENT_OFF = "Off";

    private static final String STATE_MANAGED = "MANAGED";
    private static final String STATE_OTHER_MDM = "OTHER_MDM";
    private static final String STATE_PENDING = "PENDING";
    private static final String STATE_UNENROLLED = "UNENROLLED";
    private static final String ENROLLMENT_METHOD_AGENT = "AGENT";

    private final WindowsMdmProfileReader profiles;
    private final FleetMdmClientProvider fleet;
    private final ToolConnectionRepository connections;
    private final TenantIdProvider tenants;

    public View read(Machine machine) {
        String tenant = tenants.getTenantId();
        if (!tenant.equals(machine.getTenantId())) {
            log.debug("No MDM view for a PC outside tenantId={}", tenant);
            return null;
        }
        List<DeviceProfile> assigned = profiles.deviceProfiles(machine);
        return hostMdm(machine).flatMap(mdm -> toView(mdm, assigned))
                .orElseGet(() -> managedViewFromAssignments(assigned));
    }

    private static View managedViewFromAssignments(List<DeviceProfile> assigned) {
        return assigned.isEmpty() ? null : new View(STATE_MANAGED, null, assigned);
    }

    private Optional<Host.Mdm> hostMdm(Machine machine) {
        List<Long> hosts = connections.findOnPrimaryByTenantIdAndMachineIdInAndToolTypeAndStatus(
                        machine.getTenantId(), List.of(machine.getMachineId()), ToolType.FLEET_MDM,
                        ConnectionStatus.CONNECTED).stream()
                .map(connection -> toLong(connection.getAgentToolId(), 0)).filter(id -> id > 0).distinct().toList();
        if (hosts.size() != 1) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(fleet.client().getHostById(hosts.getFirst())).map(Host::getMdm);
        } catch (FleetMdmException unavailable) {
            log.debug("Fleet MDM state unavailable for machineId={}", machine.getMachineId());
            return Optional.empty();
        }
    }

    private static Optional<View> toView(Host.Mdm mdm, List<DeviceProfile> assigned) {
        if (Boolean.TRUE.equals(mdm.connectedToFleet())) {
            return Optional.of(new View(STATE_MANAGED, null, assigned));
        }
        boolean anotherProvider = hasText(mdm.name()) && hasText(mdm.enrollmentStatus())
                && mdm.enrollmentStatus().startsWith(FLEET_ENROLLMENT_ON_PREFIX);
        if (anotherProvider) {
            return Optional.of(new View(STATE_OTHER_MDM, mdm.name(), List.of()));
        }
        if (FLEET_ENROLLMENT_PENDING.equals(mdm.enrollmentStatus())) {
            return Optional.of(new View(STATE_PENDING, null, List.of()));
        }
        if (isUnenrolled(mdm)) {
            return Optional.of(new View(STATE_UNENROLLED, null, List.of()));
        }
        return Optional.empty();
    }

    private static boolean isUnenrolled(Host.Mdm mdm) {
        String enrollmentStatus = mdm.enrollmentStatus();
        return Boolean.FALSE.equals(mdm.connectedToFleet())
                && (!hasText(enrollmentStatus) || FLEET_ENROLLMENT_OFF.equals(enrollmentStatus));
    }

    /** The Windows management state and profiles visible on the PC details page. */
    public record View(String state, String otherMdmName, List<DeviceProfile> profiles) {
        public String getPlatform() {
            return OsType.WINDOWS.name();
        }

        public String getMethod() {
            return ENROLLMENT_METHOD_AGENT;
        }

        public boolean isSupervised() {
            return false;
        }

        public List<String> getAvailableCommands() {
            return List.of();
        }

        public List<String> getAvailableActions() {
            return List.of();
        }
    }
}
