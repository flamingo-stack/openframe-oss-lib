package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetHostIds;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MdmMachineRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static com.openframe.api.service.device.FleetDeviceActions.isManagedWindows;
import static com.openframe.api.service.device.FleetDeviceActions.isRefusal;
import static com.openframe.data.document.audit.AuditAction.DEVICE_WIPE;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class DeviceWipeService {

    // Longer than the Fleet client's 30-second request timeout
    private static final Duration FLEET_ANSWER_WINDOW = Duration.ofMinutes(1);

    private final DeviceService deviceService;
    private final FleetHostIds fleetHostIds;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final MdmMachineRepository mdmMachineRepository;

    // TODO(CU-17tkuw6a582): mdm.wipe and WIPE in mdm.actions, once Machine.mdm is served
    @Audited(action = DEVICE_WIPE, targetId = "#machineId", storeIfUnchanged = true)
    public Machine wipeWindowsDevice(@NotBlank String machineId, @NotBlank String confirmation, @NotBlank String requestedBy) {
        Machine machine = deviceService.findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        if (!isManagedWindows(machine)) {
            throw new BadRequestException("Only a managed Windows device can be wiped");
        }
        if (!isNameOf(machine, confirmation.strip())) {
            throw new BadRequestException("The confirmation does not match the device's name");
        }
        long hostId = fleetHostIds.findFleetHostId(machineId)
                .orElseThrow(() -> new BadRequestException("The device is not connected to Fleet"));
        FleetMdmClient fleet = fleetMdmClientProvider.client();

        DeviceWipe wipe = pendingWipe(requestedBy);
        Machine wiping = startWipe(machineId, wipe);
        DeviceWipe previousWipe = wiping.getWipe();
        wiping.setWipe(wipe);
        wiping.setUpdatedAt(wipe.getRequestedAt());
        requestWipe(fleet, hostId, wiping, previousWipe);
        log.info("Wipe requested for machineId={}, Fleet host {}", machineId, hostId);
        return wiping;
    }

    private static DeviceWipe pendingWipe(String requestedBy) {
        String requestId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        return DeviceWipe.builder()
                .requestId(requestId)
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy(requestedBy)
                .requestedAt(now)
                .build();
    }

    // Written before Fleet is asked: an online device can answer before the call returns
    private Machine startWipe(String machineId, DeviceWipe wipe) {
        Instant stillInFlightSince = wipe.getRequestedAt().minus(FLEET_ANSWER_WINDOW);
        return mdmMachineRepository.startWipe(machineId, wipe, stillInFlightSince)
                .orElseThrow(() -> new ConflictException("The device has changed or its wipe was requested less than a minute ago"));
    }

    private void requestWipe(FleetMdmClient fleet, long hostId, Machine wiping, DeviceWipe previousWipe) {
        try {
            fleet.wipeHost(hostId, WindowsWipeType.DO_WIPE_PROTECTED);
        } catch (FleetMdmApiException failure) {
            if (isRefusal(failure)) {
                takeBackWipe(wiping, previousWipe, failure);
            }
            throw failure;
        }
    }

    private void takeBackWipe(Machine wiping, DeviceWipe previousWipe, FleetMdmApiException refusal) {
        String machineId = wiping.getMachineId();
        String requestId = wiping.getWipe().getRequestId();
        try {
            mdmMachineRepository.takeBackWipe(machineId, requestId, previousWipe);
        } catch (RuntimeException takeBackFailure) {
            log.error("Failed to take back the refused wipe of machineId={}", machineId, takeBackFailure);
            refusal.addSuppressed(takeBackFailure);
        }
    }

    private static boolean isNameOf(Machine machine, String confirmation) {
        return Stream.of(machine.getNickname(), machine.getDisplayName(), machine.getHostname())
                .filter(name -> isNotBlank(name))
                .anyMatch(name -> name.strip().equals(confirmation));
    }
}
