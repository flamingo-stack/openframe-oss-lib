package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

/** Queues the Fleet host of a deleted Windows PC or Mac for deletion. */
@Slf4j
@Service
@RequiredArgsConstructor
public class FleetHostDeletionRequests {

    private final ToolConnectionRepository toolConnectionRepository;
    private final FleetHostDeletionRepository deletions;

    public void request(Machine machine) {
        boolean inFleetMdm = machine.getOsType() == OsType.WINDOWS || machine.isMac();
        if (!inFleetMdm || machine.getTenantId() == null) {
            return;
        }
        fleetHostIdOf(machine.getMachineId()).ifPresent(hostId -> queue(machine, hostId));
    }

    private void queue(Machine machine, long hostId) {
        deletions.request(machine.getTenantId(), machine.getMachineId(), machine.getEnrollmentId(), hostId,
                Instant.now());
        log.info("Fleet host {} of deleted machineId={} tenantId={} is queued for deletion", hostId,
                machine.getMachineId(), machine.getTenantId());
    }

    private Optional<Long> fleetHostIdOf(String machineId) {
        return toolConnectionRepository.findByMachineIdAndToolType(machineId, ToolType.FLEET_MDM)
                .map(ToolConnection::getAgentToolId)
                .flatMap(FleetHostDeletionRequests::positiveId);
    }

    private static Optional<Long> positiveId(String agentToolId) {
        try {
            long id = Long.parseLong(agentToolId);
            return id > 0 ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException notAFleetHostId) {
            return Optional.empty();
        }
    }
}
