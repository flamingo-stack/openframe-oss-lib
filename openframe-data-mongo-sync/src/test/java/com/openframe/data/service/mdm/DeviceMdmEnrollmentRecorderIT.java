package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceMdmEnrollmentRecorderIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "mdm-enrollment-it-m-1";
    private static final String OTHER_MACHINE_ID = "mdm-enrollment-it-m-2";
    private static final String TENANT_ID = "tenant-mdm-enrollment-it";
    private static final Instant ENROLLED_AT = Instant.parse("2026-12-10T10:00:00Z");

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineWriter machineWriter;

    @Autowired
    private MachineRepository machines;

    private DeviceMdmEnrollmentRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new DeviceMdmEnrollmentRecorder(machineWriter);
        mongoTemplate.remove(Query.query(Criteria.where("machineId").in(MACHINE_ID, OTHER_MACHINE_ID)), Machine.class);
        saveMachine(MACHINE_ID, null);
        saveMachine(OTHER_MACHINE_ID, null);
    }

    @Test
    void record_neverSynced_storesTheEnrollmentOnThatMachineOnly() {
        // setup
        DeviceMdmEnrollment managed = managed();

        // execution
        boolean recorded = recorder.record(TENANT_ID, MACHINE_ID, null, managed);

        // verifications
        assertThat(recorded).isTrue();
        assertThat(stored(MACHINE_ID).getMdmEnrollment()).isEqualTo(managed);
        assertThat(stored(OTHER_MACHINE_ID).getMdmEnrollment()).isNull();
    }

    @Test
    void record_overTheStateItWasDerivedFrom_replacesTheEnrollment() {
        // setup
        saveMachine(MACHINE_ID, pending());
        DeviceMdmEnrollment managed = managed();

        // execution
        boolean recorded = recorder.record(TENANT_ID, MACHINE_ID, DeviceMdmEnrollmentState.PENDING, managed);

        // verifications
        assertThat(recorded).isTrue();
        assertThat(stored(MACHINE_ID).getMdmEnrollment()).isEqualTo(managed);
    }

    @Test
    void record_stateChangedSinceTheRead_leavesTheNewerStateAlone() {
        // setup
        DeviceMdmEnrollment newer = managed();
        saveMachine(MACHINE_ID, newer);

        // execution
        boolean recorded = recorder.record(TENANT_ID, MACHINE_ID, DeviceMdmEnrollmentState.PENDING, pending());

        // verifications
        assertThat(recorded).isFalse();
        assertThat(stored(MACHINE_ID).getMdmEnrollment()).isEqualTo(newer);
    }

    @Test
    void record_machineOfAnotherTenant_isNotWritten() {
        // execution
        boolean recorded = recorder.record("tenant-other", MACHINE_ID, null, managed());

        // verifications
        assertThat(recorded).isFalse();
        assertThat(stored(MACHINE_ID).getMdmEnrollment()).isNull();
    }

    private Machine stored(String machineId) {
        return machines.findByMachineId(machineId).orElseThrow();
    }

    private void saveMachine(String machineId, DeviceMdmEnrollment enrollment) {
        Machine machine = machines.findByMachineId(machineId).orElseGet(Machine::new);
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(DeviceStatus.MANAGED);
        machine.setMdmEnrollment(enrollment);
        mongoTemplate.save(machine);
    }

    private static DeviceMdmEnrollment managed() {
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.MANAGED)
                .enrolledAt(ENROLLED_AT)
                .build();
    }

    private static DeviceMdmEnrollment pending() {
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.PENDING)
                .build();
    }
}
