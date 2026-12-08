package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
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

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MdmMachineRepositoryLockIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "lock-it-m-1";
    private static final String OTHER_MACHINE_ID = "lock-it-m-2";
    private static final String TENANT_ID = "tenant-lock-it";
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-04T10:15:30Z");
    private static final Instant MINUTE_BEFORE = REQUESTED_AT.minusSeconds(60);

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MdmMachineRepository repository;

    @Autowired
    private MachineRepository machines;

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(Query.query(Criteria.where("machineId").in(MACHINE_ID, OTHER_MACHINE_ID)), Machine.class);
        saveMachine(MACHINE_ID);
        saveMachine(OTHER_MACHINE_ID);
    }

    @Test
    void startLock_neverLocked_storesTheLockAndReturnsTheMachineBeforeIt() {
        // setup
        Machine machine = stored(MACHINE_ID);
        DeviceLock lock = lock("lock-1", DeviceLockState.LOCK_PENDING);

        // execution
        Optional<Machine> before = repository.startLock(MACHINE_ID, lock, MINUTE_BEFORE);

        // verifications
        assertThat(before).map(Machine::getMachineId).contains(MACHINE_ID);
        assertThat(before).map(Machine::getLock).isEmpty();
        Machine started = stored(MACHINE_ID);
        assertThat(started.getLock()).isEqualTo(lock);
        assertThat(started.getVersion()).isGreaterThan(machine.getVersion());
        assertThat(started.getUpdatedAt()).isEqualTo(REQUESTED_AT);
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNull();
    }

    @Test
    void startLock_pendingRequestStillInFlight_leavesItAndReturnsNothing() {
        // setup
        DeviceLock first = lock("lock-1", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, first, MINUTE_BEFORE);

        // execution
        Optional<Machine> before = repository.startLock(MACHINE_ID, lock("lock-2", DeviceLockState.LOCK_PENDING),
                REQUESTED_AT);

        // verifications
        assertThat(before).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(first);
    }

    @Test
    void startLock_pendingRequestNoLongerInFlight_replacesIt() {
        // setup
        DeviceLock first = lock("lock-1", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceLock second = lock("lock-2", DeviceLockState.LOCK_PENDING);

        // execution
        Optional<Machine> before = repository.startLock(MACHINE_ID, second, REQUESTED_AT.plusMillis(1));

        // verifications
        assertThat(before).map(Machine::getLock).contains(first);
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(second);
    }

    @Test
    void startLock_lockedBefore_replacesItWhateverItsAge() {
        // setup
        DeviceLock locked = lock("lock-1", DeviceLockState.LOCKED);
        Machine machine = stored(MACHINE_ID);
        machine.setLock(locked);
        mongoTemplate.save(machine);
        DeviceLock next = lock("lock-2", DeviceLockState.LOCK_PENDING);

        // execution
        Optional<Machine> before = repository.startLock(MACHINE_ID, next, MINUTE_BEFORE);

        // verifications
        assertThat(before).map(Machine::getLock).contains(locked);
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(next);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void startLock_machineNoLongerConnected_writesNothing(DeviceStatus status) {
        // setup
        Machine machine = stored(MACHINE_ID);
        machine.setStatus(status);
        mongoTemplate.save(machine);

        // execution
        Optional<Machine> before = repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING),
                MINUTE_BEFORE);

        // verifications
        assertThat(before).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isNull();
    }

    @Test
    void takeBackLock_thisRequestStillPending_putsThePreviousLockBack() {
        // setup
        DeviceLock previous = lock("lock-0", DeviceLockState.LOCKED);
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        repository.takeBackLock(MACHINE_ID, "lock-1", previous);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(previous);
    }

    @Test
    void takeBackLock_noPreviousLock_leavesNoneAndTheOtherMachineAlone() {
        // setup
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        repository.startLock(OTHER_MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        repository.takeBackLock(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNotNull();
    }

    @Test
    void takeBackLock_anotherRequest_leavesItsLock() {
        // setup
        DeviceLock other = lock("lock-2", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, other, MINUTE_BEFORE);

        // execution
        repository.takeBackLock(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(other);
    }

    @Test
    void takeBackLock_lockAlreadyRan_leavesIt() {
        // setup
        DeviceLock locked = lock("lock-1", DeviceLockState.LOCKED);
        Machine machine = stored(MACHINE_ID);
        machine.setLock(locked);
        mongoTemplate.save(machine);

        // execution
        repository.takeBackLock(MACHINE_ID, "lock-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(locked);
    }

    @Test
    void completeLock_pendingLockRequestedBeforeTheResult_locksTheDevice() {
        // setup
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        Optional<Machine> locked = repository.completeLock(TENANT_ID, MACHINE_ID, lockedAt, lockedAt.plusSeconds(5));

        // verifications
        assertThat(locked).map(Machine::getLock).map(DeviceLock::getState).contains(DeviceLockState.LOCKED);
        DeviceLock stored = stored(MACHINE_ID).getLock();
        assertThat(stored.getState()).isEqualTo(DeviceLockState.LOCKED);
        assertThat(stored.getLockedAt()).isEqualTo(lockedAt);
        assertThat(stored.getMessage()).isEqualTo("Call +1 555 0142");
        assertThat(stored.getRequestId()).isEqualTo("lock-1");
    }

    @Test
    void completeLock_sameResultAgain_matchesAgain() {
        // setup
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);
        repository.completeLock(TENANT_ID, MACHINE_ID, lockedAt, lockedAt.plusSeconds(5));

        // execution
        Optional<Machine> again = repository.completeLock(TENANT_ID, MACHINE_ID, lockedAt, lockedAt.plusSeconds(5));

        // verifications
        assertThat(again).isPresent();
    }

    @Test
    void completeLock_lockRequestedAfterTheResult_leavesIt() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, pending, MINUTE_BEFORE);
        Instant olderResult = REQUESTED_AT.minusSeconds(60);

        // execution
        Optional<Machine> locked = repository.completeLock(TENANT_ID, MACHINE_ID, olderResult, olderResult.plusSeconds(5));

        // verifications
        assertThat(locked).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
    }

    @Test
    void completeLock_anotherTenant_leavesTheDevice() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, pending, MINUTE_BEFORE);
        Instant lockedAt = REQUESTED_AT.plusSeconds(40);

        // execution
        Optional<Machine> locked = repository.completeLock("tenant-2", MACHINE_ID, lockedAt, lockedAt.plusSeconds(5));

        // verifications
        assertThat(locked).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
    }

    @Test
    void clearLock_lockedDevice_removesTheLock() {
        // setup
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        repository.completeLock(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40), REQUESTED_AT.plusSeconds(45));
        repository.startLock(OTHER_MACHINE_ID, lock("lock-2", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);

        // execution
        Optional<Machine> cleared = repository.clearLock(TENANT_ID, MACHINE_ID,
                EnumSet.of(DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED), REQUESTED_AT.plusSeconds(600));

        // verifications
        assertThat(cleared).map(Machine::getLock).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getLock()).isNotNull();
    }

    @Test
    void clearLock_onlyPendingAsked_leavesALockedDevice() {
        // setup
        repository.startLock(MACHINE_ID, lock("lock-1", DeviceLockState.LOCK_PENDING), MINUTE_BEFORE);
        repository.completeLock(TENANT_ID, MACHINE_ID, REQUESTED_AT.plusSeconds(40), REQUESTED_AT.plusSeconds(45));

        // execution
        Optional<Machine> cleared = repository.clearLock(TENANT_ID, MACHINE_ID, EnumSet.of(DeviceLockState.LOCK_PENDING),
                REQUESTED_AT.plusSeconds(600));

        // verifications
        assertThat(cleared).isEmpty();
        assertThat(stored(MACHINE_ID).getLock().getState()).isEqualTo(DeviceLockState.LOCKED);
    }

    @Test
    void clearLock_lockRequestedAfterTheResult_leavesIt() {
        // setup
        DeviceLock pending = lock("lock-1", DeviceLockState.LOCK_PENDING);
        repository.startLock(MACHINE_ID, pending, MINUTE_BEFORE);

        // execution
        Optional<Machine> cleared = repository.clearLock(TENANT_ID, MACHINE_ID, EnumSet.of(DeviceLockState.LOCK_PENDING),
                REQUESTED_AT.minusSeconds(1));

        // verifications
        assertThat(cleared).isEmpty();
        assertThat(stored(MACHINE_ID).getLock()).isEqualTo(pending);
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
