package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.DEVICE_WIPE;
import static com.openframe.data.service.machine.MachineFields.WIPE;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.isNumeric;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class DeviceWipeService {

    private final DeviceService deviceService;
    private final ToolConnectionRepository toolConnectionRepository;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final MachineWriter machineWriter;

    // TODO(CU-17tkuw6a582): mdm.wipe and WIPE in mdm.availableActions, once Machine.mdm is served
    @Audited(action = DEVICE_WIPE, targetId = "#machineId", storeIfUnchanged = true)
    public Machine wipeWindowsDevice(@NotBlank String machineId, @NotBlank String confirmation, @NotBlank String requestedBy) {
        Machine machine = deviceService.findByMachineId(machineId)
                .orElseThrow(() -> deviceNotFound(machineId));
        if (!isManagedWindows(machine)) {
            throw new BadRequestException("Only a managed Windows device can be wiped");
        }
        if (!isNameOf(machine, confirmation.strip())) {
            throw new BadRequestException("The confirmation does not match the device's name");
        }
        long hostId = fleetHostId(machine)
                .orElseThrow(() -> new BadRequestException("The device is not connected to Fleet"));
        FleetMdmClient fleet = fleetMdmClientProvider.client();

        MachineWriteResult pending = markWipePending(machineId, requestedBy);
        requestWipe(fleet, hostId, pending);
        log.info("Wipe requested for machineId={}, Fleet host {}", machineId, hostId);
        return pending.after();
    }

    // Written before Fleet is asked: an online device can answer, and its result arrive, before the call returns
    private MachineWriteResult markWipePending(String machineId, String requestedBy) {
        DeviceWipe wipe = DeviceWipe.builder()
                .requestId(UUID.randomUUID().toString())
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy(requestedBy)
                .requestedAt(Instant.now())
                .build();
        return machineWriter.update(machineId, machineUpdate().set(WIPE, wipe))
                .orElseThrow(() -> deviceNotFound(machineId));
    }

    // Fleet decides whether the device can be wiped, a second time too. Any other failure leaves the wipe pending: Fleet may
    // have queued it, and a retry either queues it or is refused because it is.
    private void requestWipe(FleetMdmClient fleet, long hostId, MachineWriteResult pending) {
        try {
            fleet.wipeHost(hostId, WindowsWipeType.DO_WIPE_PROTECTED);
        } catch (FleetMdmApiException failure) {
            if (isRefusal(failure)) {
                restorePreviousWipe(pending, failure);
            }
            throw failure;
        }
    }

    private static boolean isRefusal(FleetMdmApiException failure) {
        HttpStatus status = HttpStatus.resolve(failure.getStatusCode());
        return status != null && status.is4xxClientError();
    }

    private void restorePreviousWipe(MachineWriteResult pending, FleetMdmApiException refusal) {
        String machineId = pending.after().getMachineId();
        Criteria stillThisRequest = Criteria.where(WIPE.path() + ".requestId").is(pending.after().getWipe().getRequestId())
                .and(WIPE.path() + ".state").is(DeviceWipeState.WIPE_PENDING);
        DeviceWipe previous = pending.before().getWipe();
        try {
            machineWriter.update(machineId, stillThisRequest, machineUpdate().set(WIPE, previous));
        } catch (RuntimeException restoreFailure) {
            log.error("Failed to take back the refused wipe of machineId={}", machineId, restoreFailure);
            refusal.addSuppressed(restoreFailure);
        }
    }

    private static DeviceNotFoundException deviceNotFound(String machineId) {
        return new DeviceNotFoundException("Device not found: " + machineId);
    }

    private static boolean isManagedWindows(Machine machine) {
        return DeviceStatus.CONNECTED.contains(machine.getStatus()) && machine.getOsType() == OsType.WINDOWS;
    }

    private static boolean isNameOf(Machine machine, String confirmation) {
        return Stream.of(machine.getNickname(), machine.getDisplayName(), machine.getHostname())
                .filter(name -> isNotBlank(name))
                .anyMatch(name -> name.strip().equals(confirmation));
    }

    private Optional<Long> fleetHostId(Machine machine) {
        return toolConnectionRepository.findByMachineIdAndToolType(machine.getMachineId(), ToolType.FLEET_MDM)
                .map(ToolConnection::getAgentToolId)
                .filter(agentToolId -> isNumeric(agentToolId))
                .map(Long::valueOf);
    }
}
