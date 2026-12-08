package com.openframe.data.service.rmm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.repository.device.MdmMachineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceLockRecorder {

    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);
    private static final Set<DeviceLockState> PENDING = EnumSet.of(DeviceLockState.LOCK_PENDING);
    private static final Set<DeviceLockState> PENDING_OR_LOCKED = EnumSet.of(DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED);

    private final MdmMachineRepository mdmMachineRepository;

    public boolean recordLocked(String tenantId, String machineId, Instant lockedAt) {
        Instant requestedUntil = lockedAt.plus(CLOCK_DRIFT);
        boolean locked = mdmMachineRepository.completeLock(tenantId, machineId, lockedAt, requestedUntil).isPresent();
        if (locked) {
            log.info("Locked machineId={} tenantId={}", machineId, tenantId);
        }
        return locked;
    }

    public boolean recordLockFailed(String tenantId, String machineId, Instant failedAt) {
        Instant requestedUntil = failedAt.plus(CLOCK_DRIFT);
        boolean cleared = mdmMachineRepository.clearLock(tenantId, machineId, PENDING, requestedUntil).isPresent();
        if (cleared) {
            log.info("Lock of machineId={} tenantId={} failed", machineId, tenantId);
        }
        return cleared;
    }

    public boolean recordUnlocked(String tenantId, String machineId, Instant unlockedAt) {
        Instant requestedUntil = unlockedAt.plus(CLOCK_DRIFT);
        boolean cleared = mdmMachineRepository.clearLock(tenantId, machineId, PENDING_OR_LOCKED, requestedUntil).isPresent();
        if (cleared) {
            log.info("Unlocked machineId={} tenantId={}", machineId, tenantId);
        }
        return cleared;
    }
}
