package com.openframe.data.service.rmm;

import com.openframe.data.repository.device.MdmMachineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceWipeRecorder {

    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    private final MdmMachineRepository mdmMachineRepository;
    private final DeletedMachineCleanup machineCleanup;

    public boolean recordWiped(String tenantId, String machineId, Instant wipedAt) {
        Instant requestedUntil = wipedAt.plus(CLOCK_DRIFT);
        boolean wiped = mdmMachineRepository.completeWipe(tenantId, machineId, wipedAt, requestedUntil).isPresent();
        if (wiped) {
            machineCleanup.cleanUpWipedMachine(tenantId, machineId);
            log.info("Wiped machineId={} tenantId={}", machineId, tenantId);
        }
        return wiped;
    }

    public boolean recordFailed(String tenantId, String machineId, String error, Instant failedAt) {
        Instant requestedUntil = failedAt.plus(CLOCK_DRIFT);
        boolean failed = mdmMachineRepository.failWipe(tenantId, machineId, error, requestedUntil).isPresent();
        if (failed) {
            log.info("Wipe of machineId={} tenantId={} failed: {}", machineId, tenantId, error);
        }
        return failed;
    }
}
