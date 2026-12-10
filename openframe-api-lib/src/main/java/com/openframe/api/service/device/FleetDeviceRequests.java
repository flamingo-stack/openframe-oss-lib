package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MdmRequest;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.rmm.MdmRequestRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.function.ObjLongConsumer;

@Slf4j
@Component
@RequiredArgsConstructor
public class FleetDeviceRequests {

    // Longer than the Fleet client's 30-second request timeout
    private static final Duration FLEET_ANSWER_WINDOW = Duration.ofMinutes(1);
    private static final int CLIENT_ERROR_FROM = 400;
    private static final int SERVER_ERROR_FROM = 500;

    private final DeviceService deviceService;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;

    public Machine requireManagedWindowsDevice(String machineId, String refusal) {
        Machine machine = deviceService.findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        if (!isManagedWindows(machine)) {
            throw new BadRequestException(refusal);
        }
        return machine;
    }

    // Recorded before Fleet is asked: an online device can answer before the call returns
    public <R extends MdmRequest> Machine send(String machineId, R request, MdmRequestRecorder<R> recorder,
                                               ObjLongConsumer<FleetMdmClient> fleetCall) {
        long hostId = fleetHostIdResolver.resolve(machineId);
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        Instant stillInFlightSince = request.getRequestedAt().minus(FLEET_ANSWER_WINDOW);
        MachineWriteResult started = recorder.recordRequested(machineId, request, stillInFlightSince);
        try {
            fleetCall.accept(fleet, hostId);
        } catch (FleetMdmApiException failure) {
            if (isRefusal(failure)) {
                takeBack(recorder, started, failure);
            }
            throw failure;
        }
        log.info("Fleet host {} asked for request {} of machineId={}", hostId, request.getRequestId(), machineId);
        return started.after();
    }

    private static void takeBack(MdmRequestRecorder<?> recorder, MachineWriteResult started, FleetMdmApiException refusal) {
        try {
            recorder.takeBack(started);
        } catch (RuntimeException takeBackFailure) {
            Machine requested = started.after();
            log.error("Failed to take back the refused request of machineId={}", requested.getMachineId(), takeBackFailure);
            refusal.addSuppressed(takeBackFailure);
        }
    }

    private static boolean isManagedWindows(Machine machine) {
        return DeviceStatus.CONNECTED.contains(machine.getStatus()) && machine.getOsType() == OsType.WINDOWS;
    }

    private static boolean isRefusal(FleetMdmApiException failure) {
        int status = failure.getStatusCode();
        return status >= CLIENT_ERROR_FROM && status < SERVER_ERROR_FROM;
    }
}
