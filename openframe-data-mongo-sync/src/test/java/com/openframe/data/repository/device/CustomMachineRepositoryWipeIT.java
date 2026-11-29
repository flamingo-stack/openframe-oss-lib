package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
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

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomMachineRepositoryWipeIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "m-1";
    private static final String OTHER_MACHINE_ID = "m-2";
    private static final Instant REQUESTED_AT = Instant.parse("2026-11-29T10:15:30Z");
    private static final Instant MINUTE_BEFORE = REQUESTED_AT.minusSeconds(60);

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineRepository repository;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Machine.class);
        saveMachine(MACHINE_ID);
        saveMachine(OTHER_MACHINE_ID);
    }

    @Test
    void startWipe_neverWiped_storesTheWipeAndReturnsTheMachineBeforeIt() {
        // setup
        Machine machine = stored(MACHINE_ID);
        DeviceWipe wipe = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe(MACHINE_ID, wipe, MINUTE_BEFORE);

        // verifications
        assertThat(before).map(Machine::getMachineId).contains(MACHINE_ID);
        assertThat(before).map(Machine::getWipe).isEmpty();
        Machine started = stored(MACHINE_ID);
        assertThat(started.getWipe()).isEqualTo(wipe);
        assertThat(started.getStatus()).isEqualTo(DeviceStatus.MANAGED);
        assertThat(started.getVersion()).isGreaterThan(machine.getVersion());
        assertThat(started.getUpdatedAt()).isEqualTo(REQUESTED_AT);
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNull();
    }

    @Test
    void startWipe_pendingRequestStillInFlight_leavesItAndReturnsNothing() {
        // setup
        DeviceWipe first = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);
        repository.startWipe(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceWipe second = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe(MACHINE_ID, second, REQUESTED_AT);

        // verifications
        assertThat(before).isEmpty();
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(first);
    }

    @Test
    void startWipe_pendingRequestNoLongerInFlight_replacesIt() {
        // setup
        DeviceWipe first = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);
        repository.startWipe(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceWipe second = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe(MACHINE_ID, second, REQUESTED_AT.plusMillis(1));

        // verifications
        assertThat(before).map(Machine::getWipe).contains(first);
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(second);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceWipeState.class, mode = EnumSource.Mode.EXCLUDE, names = "WIPE_PENDING")
    void startWipe_lastWipeIsOver_replacesItWhateverItsAge(DeviceWipeState state) {
        // setup
        DeviceWipe last = wipe("wipe-1", state);
        Machine machine = stored(MACHINE_ID);
        machine.setWipe(last);
        mongoTemplate.save(machine);
        DeviceWipe next = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe(MACHINE_ID, next, MINUTE_BEFORE);

        // verifications
        assertThat(before).map(Machine::getWipe).contains(last);
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(next);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED"})
    void startWipe_machineNoLongerConnected_writesNothing(DeviceStatus status) {
        // setup
        Machine machine = stored(MACHINE_ID);
        machine.setStatus(status);
        mongoTemplate.save(machine);
        DeviceWipe wipe = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe(MACHINE_ID, wipe, MINUTE_BEFORE);

        // verifications
        assertThat(before).isEmpty();
        assertThat(stored(MACHINE_ID).getWipe()).isNull();
    }

    @Test
    void startWipe_unknownMachine_returnsNothing() {
        // setup
        DeviceWipe wipe = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);

        // execution
        Optional<Machine> before = repository.startWipe("unknown", wipe, MINUTE_BEFORE);

        // verifications
        assertThat(before).isEmpty();
    }

    @Test
    void takeBackWipe_thisRequestStillPending_putsThePreviousWipeBack() {
        // setup
        DeviceWipe previous = wipe("wipe-0", DeviceWipeState.FAILED);
        repository.startWipe(MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);

        // execution
        repository.takeBackWipe(MACHINE_ID, "wipe-1", previous);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(previous);
    }

    @Test
    void takeBackWipe_noPreviousWipe_leavesNone() {
        // setup
        repository.startWipe(MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);
        repository.startWipe(OTHER_MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);

        // execution
        repository.takeBackWipe(MACHINE_ID, "wipe-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNotNull();
    }

    @Test
    void takeBackWipe_anotherRequest_leavesItsWipe() {
        // setup
        DeviceWipe other = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);
        repository.startWipe(MACHINE_ID, other, MINUTE_BEFORE);

        // execution
        repository.takeBackWipe(MACHINE_ID, "wipe-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(other);
    }

    @Test
    void takeBackWipe_resultArrivedFirst_leavesTheResult() {
        // setup
        DeviceWipe wiped = wipe("wipe-1", DeviceWipeState.WIPED);
        Machine machine = stored(MACHINE_ID);
        machine.setWipe(wiped);
        mongoTemplate.save(machine);

        // execution
        repository.takeBackWipe(MACHINE_ID, "wipe-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(wiped);
    }

    private Machine stored(String machineId) {
        return repository.findByMachineId(machineId).orElseThrow();
    }

    private void saveMachine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId("tenant-1");
        machine.setStatus(DeviceStatus.MANAGED);
        mongoTemplate.save(machine);
    }

    private static DeviceWipe wipe(String requestId, DeviceWipeState state) {
        return DeviceWipe.builder()
                .requestId(requestId)
                .state(state)
                .requestedBy("user-1")
                .requestedAt(REQUESTED_AT)
                .build();
    }
}
