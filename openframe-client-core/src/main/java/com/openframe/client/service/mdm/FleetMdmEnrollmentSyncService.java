package com.openframe.client.service.mdm;

import com.openframe.client.service.agentregistration.fleet.FleetMdmClients;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DeviceMdmEnrollmentRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class FleetMdmEnrollmentSyncService {

    static final int HOSTS_PER_PAGE = 100;
    private static final String WINDOWS_PLATFORM = "windows";
    private static final String ORDER_BY_ID = "id";

    private final FleetMdmClients fleetMdmClients;
    private final ToolConnectionRepository toolConnectionRepository;
    private final MachineRepository machineRepository;
    private final DeviceMdmEnrollmentRecorder deviceMdmEnrollmentRecorder;
    private final FleetMdmEnrollmentMapper fleetMdmEnrollmentMapper;
    private final TenantIdProvider tenantIdProvider;

    public int sync() {
        String tenantId = tenantIdProvider.getTenantId();
        FleetMdmClient fleet = fleetMdmClients.client();
        Instant now = Instant.now();
        int page = 0;
        int hostsRead = 0;
        int changed = 0;
        List<Host> hosts;
        do {
            HostSearchRequest request = hostPage(page);
            hosts = fleet.searchHosts(request);
            hostsRead += hosts.size();
            List<Host> windowsHosts = windowsHosts(hosts);
            changed += syncHosts(tenantId, windowsHosts, now);
            page++;
        } while (hosts.size() == HOSTS_PER_PAGE);
        log.info("Fleet MDM enrollment sync: {} Fleet hosts read, {} machines changed", hostsRead, changed);
        return changed;
    }

    private int syncHosts(String tenantId, List<Host> hosts, Instant now) {
        if (hosts.isEmpty()) {
            return 0;
        }
        Map<String, Host> hostsByMachineId = hostsByMachineId(tenantId, hosts);
        List<Machine> machines = machineRepository.findByTenantIdAndMachineIdIn(tenantId, hostsByMachineId.keySet());
        int changed = 0;
        for (Machine machine : machines) {
            Host host = hostsByMachineId.get(machine.getMachineId());
            if (sync(tenantId, machine, host, now)) {
                changed++;
            }
        }
        return changed;
    }

    private boolean sync(String tenantId, Machine machine, Host host, Instant now) {
        if (machine.getOsType() != OsType.WINDOWS) {
            return false;
        }
        DeviceMdmEnrollment previous = machine.getMdmEnrollment();
        DeviceMdmEnrollment next = fleetMdmEnrollmentMapper.next(previous, host, now);
        if (next.equals(previous)) {
            return false;
        }
        DeviceMdmEnrollmentState previousState = previous == null ? null : previous.getState();
        String machineId = machine.getMachineId();
        return deviceMdmEnrollmentRecorder.record(tenantId, machineId, previousState, next);
    }

    // A connection's agentToolId is the Fleet host id once Fleet confirmed the host
    private Map<String, Host> hostsByMachineId(String tenantId, List<Host> hosts) {
        Map<String, Host> hostsByHostId = new HashMap<>();
        for (Host host : hosts) {
            String hostId = String.valueOf(host.getId());
            hostsByHostId.put(hostId, host);
        }
        List<ToolConnection> connections = toolConnectionRepository.findByTenantIdAndAgentToolIdInAndToolTypeAndStatus(
                tenantId, hostsByHostId.keySet(), ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        Map<String, Host> hostsByMachineId = new HashMap<>();
        for (ToolConnection connection : connections) {
            Host host = hostsByHostId.get(connection.getAgentToolId());
            hostsByMachineId.putIfAbsent(connection.getMachineId(), host);
        }
        return hostsByMachineId;
    }

    private static List<Host> windowsHosts(List<Host> hosts) {
        return hosts.stream()
                .filter(Objects::nonNull)
                .filter(host -> WINDOWS_PLATFORM.equals(host.getPlatform()))
                .toList();
    }

    private static HostSearchRequest hostPage(int page) {
        HostSearchRequest request = new HostSearchRequest(null, page, HOSTS_PER_PAGE);
        request.setOrderKey(ORDER_BY_ID);
        return request;
    }
}
