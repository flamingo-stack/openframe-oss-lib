package com.openframe.data.service.rmm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceLockRecorder;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceLockRecorderIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "lock-it-m-1";
    private static final String OTHER_MACHINE_ID = "lock-it-m-2";
    private static final String TENANT_ID = "tenant-lock-it";
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-04T10:15:30Z");
    private static final Instant MINUTE_BEFORE = REQUESTED_AT.minusSeconds(60);
    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineWriter machineWriter;

    @Autowired
    private MachineRepository machines;

    private DeviceLockRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new DeviceLockRecorder(machineWriter, new MdmDeviceEventRecorder(mongoTemplate));
        mongoTemplate.remove(Query.query(Criteria.where("machineId").in(MACHINE_ID, OTHER_MACHINE_ID)), Machine.class);
        saveMachine(MACHINE_ID);
        saveMachine(OTHER_MACHINE_ID);
    }

    @Test
    void recordRequested_neverLocked_storesTheLockAndReturnsTheMachineBeforeIt() {
        // setup
        Machine machine = stored(MACHINE_ID);
        DeviceLock lock = lock("lock-1", DeviceLockState.LOCK_PENDING);

        // execution
        Machine before = recorder.recordRequested(MACHINE_ID, lock, MINUTE_BEFORE).before();

        // verifications
        assertThat(before.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(before.getLock()).isNull();
        Machine started = stored(MACHINE_ID);
        assertThat(started.getLock()).isEqualTo(lock);
        assertThat(started.getVersion()).isGreaterThan(machine.getVersion());
        assertThat(started.getUpdatedAt()).isAfter(REQUESTED_AT);
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNull();
    }

    @Test
    void recordRequested_pendingRequestStillInFlight_leavesItAndConflicts() {
        // setup
        DeviceLock first = lock("lock-1", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, first, MINUTE_BEFORE);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested(MACHINE_ID, lock("lock-2", DeviceLockState.LOCK_PENDING),
                REQUESTED_AT))
                .isInstanceOf(ConflictException.class);
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(first);
    }

    @Test
    void recordRequested_pendingRequestNoLongerInFlight_replacesIt() {
        // setup
        DeviceLock first = lock("lock-1", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceLock second = lock("lock-2", DeviceLockState.LOCK_PENDING);

        // execution
        Machine before = recorder.recordRequested(MACHINE_ID, second, REQUESTED_AT.plusMillis(1)).before();

        // verifications
        assertThat(before.getLock()).isEqualTo(first);
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(second);
    }

    @Test
    void recordRequested_lockedBefore_replacesItWhateverItsAge() {
        // setup
        DeviceLock locked = lock("lock-1", DeviceLockState.LOCKED);
        Machine machine = stored(MACHINE_ID);
        machine.setLock(locked);
        mongoTemplate.save(machine);
        DeviceLock next = lock("lock-2", DeviceLockState.LOCK_PENDING);

        // execution
        Machine before = recorder.recordRequested(MACHINE_ID, next, MINUTE_BEFORE).before();

        // verifications
        assertThat(before.getLock()).isEqualTo(locked);
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(next);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void recordRequested_machineNoLongerConnected_writesNothingAndConflicts(DeviceStatus status) {
        // setup
        Machine machine = stored(MACHINE_ID);
        machine.setStatus(status);
        mongoTemplate.save(machine);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING),
                MINUTE_BEFORE))
                .isInstanceOf(ConflictException.class);
        assertThat(stored(MACHINE_ID).getLock()).isNull();
    }

    @Test
    void takeBack_refusedRequest_putsTheOneBeforeItBack() {
        // setup
        DeviceLock previous = lock("lock-0", DeviceLockState.LOCKED);
        Machine machine = stored(MACHINE_ID);
        machine.setLock(previous);
        mongoTemplate.save(machine);
        MachineWriteResult started = recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(started);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(previous);
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNull();
    }

    @Test
    void takeBack_thisRequestStillPending_putsThePreviousLockBack() {
        // setup
        DeviceLock previous = lock("lock-0", DeviceLockState.LOCKED);
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "lock-1", previous);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(previous);
    }

    @Test
    void takeBack_noPreviousLock_leavesNoneAndTheOtherMachineAlone() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordRequested(OTHER_MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNotNull();
    }

    @Test
    void takeBack_anotherRequest_leavesItsLock() {
        // setup
        DeviceLock other = lock("lock-2", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, other, MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(other);
    }

    @Test
    void takeBack_lockAlreadyRan_leavesIt() {
        // setup
        DeviceLock locked = lock("lock-1", DeviceLockState.LOCKED);
        Machine machine = stored(MACHINE_ID);
        machine.setLock(locked);
        mongoTemplate.save(machine);

        // execution
        recorder.takeBack(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(locked);
    }

    @Test
    void recordLocked_pendingLockRequestedBeforeTheResult_locksTheDevice() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        boolean locked = recorder.recordLocked(TENANT_ID, MACHINE_ID, lockedAt);

        // verifications
        assertThat(locked).isTrue();
        DeviceLock stored = stored(MACHINE_ID).getLock();
        assertThat(stored.getState()).isEqualTo(DeviceLockState.LOCKED);
        assertThat(stored.getLockedAt()).isEqualTo(lockedAt);
        assertThat(stored.getMessage()).isEqualTo("Call +1 555 0142");
        assertThat(stored.getRequestId()).isEqualTo("lock-1");
    }

    @Test
    void recordLocked_sameResultAgain_matchesAgain() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);
        recorder.recordLocked(TENANT_ID, MACHINE_ID, lockedAt);

        // execution
        boolean again = recorder.recordLocked(TENANT_ID, MACHINE_ID, lockedAt);

        // verifications
        assertThat(again).isTrue();
    }

    @Test
    void recordLocked_lockRequestedAfterTheResult_leavesIt() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, pending, MINUTE_BEFORE);
        Instant olderResult = REQUESTED_AT.minusSeconds(60);

        // execution
        boolean locked = recorder.recordLocked(TENANT_ID, MACHINE_ID, olderResult);

        // verifications
        assertThat(locked).isFalse();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
    }

    @Test
    void recordLocked_anotherTenant_leavesTheDevice() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, pending, MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        boolean locked = recorder.recordLocked("tenant-2", MACHINE_ID, lockedAt);

        // verifications
        assertThat(locked).isFalse();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
    }

    @Test
    void recordUnlocked_lockedDevice_removesTheLock() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordLocked(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40));
        recorder.recordRequested(OTHER_MACHINE_ID, lock("lock-2", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        boolean cleared = recorder.recordUnlocked(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(600));

        // verifications
        assertThat(cleared).isTrue();
        assertThat(stored(MACHINE_ID).getLock()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNotNull();
    }

    @Test
    void recordLockFailed_lockedDevice_leavesIt() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordLocked(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40));

        // execution
        boolean cleared = recorder.recordLockFailed(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(600));

        // verifications
        assertThat(cleared).isFalse();
        assertThat(stored(MACHINE_ID).getLock().getState()).isEqualTo(DeviceLockState.LOCKED);
    }

    @Test
    void recordLockFailed_lockRequestedAfterTheResult_leavesIt() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        recorder.recordRequested(MACHINE_ID, pending, MINUTE_BEFORE);

        // execution
        boolean cleared = recorder.recordLockFailed(TENANT_ID, MACHINE_ID, REQUESTED_AT.minus(CLOCK_DRIFT).minusSeconds(1));

        // verifications
        assertThat(cleared).isFalse();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
    }

    @Test
    void recordLockFailed_pendingLock_marksItFailed() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordRequested(OTHER_MACHINE_ID, lock("lock-2", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        boolean failed = recorder.recordLockFailed(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40));

        // verifications
        assertThat(failed).isTrue();
        DeviceLock stored = stored(MACHINE_ID).getLock();
        assertThat(stored.getState()).isEqualTo(DeviceLockState.LOCK_FAILED);
        assertThat(stored.getRequestId()).isEqualTo("lock-1");
        assertThat(stored.getLockedAt()).isNull();
        assertThat(stored.getFailedAt()).isEqualTo(REQUESTED_AT.plusSeconds(40));
        assertThat(stored.getError()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getLock().getState()).isEqualTo(DeviceLockState.LOCK_PENDING);
    }

    @Test
    void recordLockFailed_withThePcsReason_keepsWhenAndWhy() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        Instant failedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        boolean failed = recorder.recordLockFailed(TENANT_ID, MACHINE_ID, "BitLocker is not protecting the drive",
                failedAt);

        // verifications
        assertThat(failed).isTrue();
        DeviceLock stored = stored(MACHINE_ID).getLock();
        assertThat(stored.getState()).isEqualTo(DeviceLockState.LOCK_FAILED);
        assertThat(stored.getFailedAt()).isEqualTo(failedAt);
        assertThat(stored.getError()).isEqualTo("BitLocker is not protecting the drive");
    }

    @Test
    void recordLocked_afterAFailure_locksTheDevice() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordLockFailed(TENANT_ID, MACHINE_ID, "The lock task failed", REQUESTED_AT.plusSeconds(20));
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        boolean locked = recorder.recordLocked(TENANT_ID, MACHINE_ID, lockedAt);

        // verifications
        assertThat(locked).isTrue();
        DeviceLock stored = stored(MACHINE_ID).getLock();
        assertThat(stored.getState()).isEqualTo(DeviceLockState.LOCKED);
        assertThat(stored.getLockedAt()).isEqualTo(lockedAt);
        assertThat(stored.getFailedAt()).isNull();
        assertThat(stored.getError()).isNull();
    }

    @Test
    void recordRequested_afterAFailedLock_storesTheNewLock() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordLockFailed(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(20));
        DeviceLock retry = lock("lock-2", DeviceLockState.LOCK_PENDING);

        // execution
        recorder.recordRequested(MACHINE_ID, retry, MINUTE_BEFORE);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(retry);
    }

    @Test
    void recordUnlocked_failedLock_removesIt() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        recorder.recordLockFailed(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(20));

        // execution
        boolean cleared = recorder.recordUnlocked(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(600));

        // verifications
        assertThat(cleared).isTrue();
        assertThat(stored(MACHINE_ID).getLock()).isNull();
    }

    @Test
    void recordUnlocked_stillPendingLock_removesIt() {
        // setup
        recorder.recordRequested(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        boolean cleared = recorder.recordUnlocked(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40));

        // verifications
        assertThat(cleared).isTrue();
        assertThat(stored(MACHINE_ID).getLock()).isNull();
    }

    private Machine stored(String machineId) {
        return machines.findByMachineId(machineId).orElseThrow();
    }

    private void saveMachine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(DeviceStatus.MANAGED);
        mongoTemplate.save(machine);
    }

    private static DeviceLock lock(String requestId, DeviceLockState state) {
        return DeviceLock.builder()
                .requestId(requestId)
                .state(state)
                .message("Call +1 555 0142")
                .requestedBy("user-1")
                .requestedAt(REQUESTED_AT)
                .build();
    }
}
