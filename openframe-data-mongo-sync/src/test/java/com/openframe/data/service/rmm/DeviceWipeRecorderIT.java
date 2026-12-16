package com.openframe.data.service.rmm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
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

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceWipeRecorderIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "m-1";
    private static final String OTHER_MACHINE_ID = "m-2";
    private static final Instant REQUESTED_AT = Instant.parse("2026-11-29T10:15:30Z");
    private static final Instant FINISHED_AT = REQUESTED_AT.plusSeconds(90);
    private static final String TENANT_ID = "tenant-1";
    private static final Instant MINUTE_BEFORE = REQUESTED_AT.minusSeconds(60);
    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineWriter machineWriter;

    @Autowired
    private MachineRepository machines;

    private DeviceWipeRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new DeviceWipeRecorder(machineWriter, new MdmDeviceEventRecorder(mongoTemplate),
                mock(DeletedMachineCleanup.class));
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
        Machine before = recorder.recordRequested(MACHINE_ID, wipe, MINUTE_BEFORE).before();

        // verifications
        assertThat(before.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(before.getWipe()).isNull();
        Machine started = stored(MACHINE_ID);
        assertThat(started.getWipe()).isEqualTo(wipe);
        assertThat(started.getStatus()).isEqualTo(DeviceStatus.MANAGED);
        assertThat(started.getVersion()).isGreaterThan(machine.getVersion());
        assertThat(started.getUpdatedAt()).isAfter(REQUESTED_AT);
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNull();
    }

    @Test
    void startWipe_pendingRequestStillInFlight_leavesItAndConflicts() {
        // setup
        DeviceWipe first = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);
        recorder.recordRequested(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceWipe second = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested(MACHINE_ID, second, REQUESTED_AT))
                .isInstanceOf(ConflictException.class);
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(first);
    }

    @Test
    void startWipe_pendingRequestNoLongerInFlight_replacesIt() {
        // setup
        DeviceWipe first = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);
        recorder.recordRequested(MACHINE_ID, first, MINUTE_BEFORE);
        DeviceWipe second = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);

        // execution
        Machine before = recorder.recordRequested(MACHINE_ID, second, REQUESTED_AT.plusMillis(1)).before();

        // verifications
        assertThat(before.getWipe()).isEqualTo(first);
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
        Machine before = recorder.recordRequested(MACHINE_ID, next, MINUTE_BEFORE).before();

        // verifications
        assertThat(before.getWipe()).isEqualTo(last);
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(next);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceStatus.class, names = {"PENDING", "PENDING_DELETION", "DELETED", "ARCHIVED", "WIPED"})
    void startWipe_machineNoLongerConnected_writesNothingAndConflicts(DeviceStatus status) {
        // setup
        Machine machine = stored(MACHINE_ID);
        machine.setStatus(status);
        mongoTemplate.save(machine);
        DeviceWipe wipe = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested(MACHINE_ID, wipe, MINUTE_BEFORE))
                .isInstanceOf(ConflictException.class);
        assertThat(stored(MACHINE_ID).getWipe()).isNull();
    }

    @Test
    void startWipe_unknownMachine_conflicts() {
        // setup
        DeviceWipe wipe = wipe("wipe-1", DeviceWipeState.WIPE_PENDING);

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested("unknown", wipe, MINUTE_BEFORE))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void takeBack_refusedRequest_putsTheOneBeforeItBack() {
        // setup
        DeviceWipe previous = wipe("wipe-0", DeviceWipeState.FAILED);
        Machine machine = stored(MACHINE_ID);
        machine.setWipe(previous);
        mongoTemplate.save(machine);
        MachineWriteResult started = recorder.recordRequested(MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(started);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(previous);
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNull();
    }

    @Test
    void takeBackWipe_thisRequestStillPending_putsThePreviousWipeBack() {
        // setup
        DeviceWipe previous = wipe("wipe-0", DeviceWipeState.FAILED);
        recorder.recordRequested(MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "wipe-1", previous);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(previous);
    }

    @Test
    void takeBackWipe_noPreviousWipe_leavesNone() {
        // setup
        recorder.recordRequested(MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);
        recorder.recordRequested(OTHER_MACHINE_ID, wipe("wipe-1", DeviceWipeState.WIPE_PENDING), MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "wipe-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isNull();
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNotNull();
    }

    @Test
    void takeBackWipe_anotherRequest_leavesItsWipe() {
        // setup
        DeviceWipe other = wipe("wipe-2", DeviceWipeState.WIPE_PENDING);
        recorder.recordRequested(MACHINE_ID, other, MINUTE_BEFORE);

        // execution
        recorder.takeBack(MACHINE_ID, "wipe-1", null);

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
        recorder.takeBack(MACHINE_ID, "wipe-1", null);

        // verifications
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(wiped);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceWipeState.class, mode = EnumSource.Mode.EXCLUDE, names = "WIPED")
    void completeWipe_unfinishedWipe_becomesWipedAndKeepsItsRequest(DeviceWipeState state) {
        // setup
        Machine before = saveWipe(MACHINE_ID, state);
        saveWipe(OTHER_MACHINE_ID, state);

        // execution
        boolean completed = recorder.recordWiped(TENANT_ID, MACHINE_ID, FINISHED_AT);

        // verifications
        DeviceWipe expected = wipe("wipe-1", DeviceWipeState.WIPED);
        expected.setWipedAt(FINISHED_AT);
        Machine stored = stored(MACHINE_ID);
        assertThat(completed).isTrue();
        assertThat(stored.getWipe()).isEqualTo(expected);
        assertThat(stored.getStatus()).isEqualTo(DeviceStatus.MANAGED);
        assertThat(stored.getVersion()).isGreaterThan(before.getVersion());
        assertThat(stored.getUpdatedAt()).isAfter(REQUESTED_AT);
        assertThat(stored(OTHER_MACHINE_ID).getWipe().getState()).isEqualTo(state);
    }

    @Test
    void completeWipe_sameResultAgain_isReportedAgain() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);
        recorder.recordWiped(TENANT_ID, MACHINE_ID, FINISHED_AT);

        // execution
        boolean completed = recorder.recordWiped(TENANT_ID, MACHINE_ID, FINISHED_AT);

        // verifications
        assertThat(completed).isTrue();
        assertThat(stored(MACHINE_ID).getWipe().getWipedAt()).isEqualTo(FINISHED_AT);
    }

    @Test
    void completeWipe_laterResultOfAWipedDevice_changesNothing() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);
        recorder.recordWiped(TENANT_ID, MACHINE_ID, FINISHED_AT);
        Instant later = FINISHED_AT.plusMillis(1);

        // execution
        boolean completed = recorder.recordWiped(TENANT_ID, MACHINE_ID, later);

        // verifications
        assertThat(completed).isFalse();
        assertThat(stored(MACHINE_ID).getWipe().getWipedAt()).isEqualTo(FINISHED_AT);
    }

    @Test
    void completeWipe_requestedAtTheLastAcceptedMoment_becomesWiped() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);

        // execution
        boolean completed = recorder.recordWiped(TENANT_ID, MACHINE_ID, REQUESTED_AT.minus(CLOCK_DRIFT));

        // verifications
        assertThat(completed).isTrue();
    }

    @Test
    void completeWipe_resultOlderThanTheRequest_leavesItPending() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);
        Instant older = REQUESTED_AT.minus(CLOCK_DRIFT).minusMillis(1);

        // execution
        boolean completed = recorder.recordWiped(TENANT_ID, MACHINE_ID, older);

        // verifications
        assertThat(completed).isFalse();
        assertThat(stored(MACHINE_ID).getWipe().getState()).isEqualTo(DeviceWipeState.WIPE_PENDING);
    }

    @Test
    void completeWipe_neverRequestedOrAnotherTenant_writesNothing() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);

        // execution
        boolean neverRequested = recorder.recordWiped(TENANT_ID, OTHER_MACHINE_ID, FINISHED_AT);
        boolean otherTenant = recorder.recordWiped("tenant-2", MACHINE_ID, FINISHED_AT);

        // verifications
        assertThat(neverRequested).isFalse();
        assertThat(otherTenant).isFalse();
        assertThat(stored(OTHER_MACHINE_ID).getWipe()).isNull();
        assertThat(stored(MACHINE_ID).getWipe().getState()).isEqualTo(DeviceWipeState.WIPE_PENDING);
    }

    @Test
    void failWipe_pendingWipe_becomesFailedWithTheError() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);

        // execution
        boolean failed = recorder.recordFailed(TENANT_ID, MACHINE_ID, "refused", FINISHED_AT);

        // verifications
        DeviceWipe expected = wipe("wipe-1", DeviceWipeState.FAILED);
        expected.setError("refused");
        expected.setFailedAt(FINISHED_AT);
        assertThat(failed).isTrue();
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(value = DeviceWipeState.class, mode = EnumSource.Mode.EXCLUDE, names = "WIPE_PENDING")
    void failWipe_finishedWipe_changesNothing(DeviceWipeState state) {
        // setup
        DeviceWipe finished = saveWipe(MACHINE_ID, state).getWipe();

        // execution
        boolean failed = recorder.recordFailed(TENANT_ID, MACHINE_ID, "refused", FINISHED_AT);

        // verifications
        assertThat(failed).isFalse();
        assertThat(stored(MACHINE_ID).getWipe()).isEqualTo(finished);
    }

    @Test
    void failWipe_resultOlderThanTheRequestOrAnotherTenant_leavesItPending() {
        // setup
        saveWipe(MACHINE_ID, DeviceWipeState.WIPE_PENDING);
        Instant older = REQUESTED_AT.minus(CLOCK_DRIFT).minusMillis(1);

        // execution
        boolean stale = recorder.recordFailed(TENANT_ID, MACHINE_ID, "refused", older);
        boolean otherTenant = recorder.recordFailed("tenant-2", MACHINE_ID, "refused", FINISHED_AT);

        // verifications
        assertThat(stale).isFalse();
        assertThat(otherTenant).isFalse();
        assertThat(stored(MACHINE_ID).getWipe().getState()).isEqualTo(DeviceWipeState.WIPE_PENDING);
    }

    @ParameterizedTest
    @EnumSource(DeviceWipeState.class)
    void existsByWipeState_onlyTheDeviceOfTheTenantInThatState(DeviceWipeState state) {
        // setup
        saveWipe(MACHINE_ID, state);

        // execution
        boolean wiped = machines.existsByTenantIdAndMachineIdAndWipeState(TENANT_ID, MACHINE_ID, DeviceWipeState.WIPED);
        boolean otherTenant = machines.existsByTenantIdAndMachineIdAndWipeState("tenant-2", MACHINE_ID, state);
        boolean neverWiped = machines.existsByTenantIdAndMachineIdAndWipeState(TENANT_ID, OTHER_MACHINE_ID, state);

        // verifications
        assertThat(wiped).isEqualTo(state == DeviceWipeState.WIPED);
        assertThat(otherTenant).isFalse();
        assertThat(neverWiped).isFalse();
    }

    private Machine saveWipe(String machineId, DeviceWipeState state) {
        Machine machine = stored(machineId);
        DeviceWipe wipe = wipe("wipe-1", state);
        if (state == DeviceWipeState.FAILED) {
            wipe.setError("refused earlier");
            wipe.setFailedAt(REQUESTED_AT.plusSeconds(30));
        }
        machine.setWipe(wipe);
        return mongoTemplate.save(machine);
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

    private static DeviceWipe wipe(String requestId, DeviceWipeState state) {
        return DeviceWipe.builder()
                .requestId(requestId)
                .state(state)
                .requestedBy("user-1")
                .requestedAt(REQUESTED_AT)
                .build();
    }
}
