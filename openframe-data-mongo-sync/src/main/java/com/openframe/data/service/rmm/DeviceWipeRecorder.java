package com.openframe.data.service.rmm;

import com.openframe.data.repository.device.MachineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceWipeRecorder {

    // Fleet stamps a result with its own clock; a result older than the request belongs to an earlier wipe
    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    private final MachineRepository machineRepository;
    private final DeletedMachineCleanup machineCleanup;

    // Safe to repeat with the same result, so a cleanup that failed is run again
    public boolean recordWiped(String tenantId, String machineId, Instant wipedAt) {
        Instant requestedUntil = wipedAt.plus(CLOCK_DRIFT);
        boolean wiped = machineRepository.completeWipe(tenantId, machineId, wipedAt, requestedUntil).isPresent();
        if (wiped) {
            machineCleanup.cleanUpWipedMachine(tenantId, machineId);
            log.info("Wiped machineId={} tenantId={}", machineId, tenantId);
        }
        return wiped;
    }

    public boolean recordFailed(String tenantId, String machineId, String error, Instant failedAt) {
        Instant requestedUntil = failedAt.plus(CLOCK_DRIFT);
        boolean failed = machineRepository.failWipe(tenantId, machineId, error, requestedUntil).isPresent();
        if (failed) {
            log.info("Wipe of machineId={} tenantId={} failed: {}", machineId, tenantId, error);
        }
        return failed;
    }
}
