package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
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
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceMdmStateRecorderIT extends BaseMongoIntegrationTest {

    private static final String MACHINE_ID = "mdm-state-it-m-1";
    private static final String TENANT_ID = "tenant-mdm-state-it";
    private static final String OTHER_TENANT_ID = "tenant-mdm-state-it-other";
    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineWriter machineWriter;

    @Autowired
    private MachineRepository machines;

    private DeviceMdmStateRecorder recorder;

    @BeforeEach
    void setUp() {
        recorder = new DeviceMdmStateRecorder(machines, machineWriter);
        mongoTemplate.remove(Query.query(Criteria.where("machineId").is(MACHINE_ID)), Machine.class);
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(DeviceStatus.ONLINE);
        mongoTemplate.save(machine);
    }

    @Test
    void recordHostMdm_enrolledWithBitLockerEncrypting_storesEnrollmentAndBitLocker() {
        // execution
        boolean recorded = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledAt(NOW));

        // verifications
        assertThat(recorded).isTrue();
        Machine machine = stored();
        assertThat(machine.isMdmManaged()).isTrue();
        assertThat(machine.getMdmEnrollment().getEnrolledAt()).isEqualTo(NOW);
        assertThat(machine.getDiskEncryption().getBitLockerOn()).isTrue();
        assertThat(machine.getDiskEncryption().getConversionStatus())
                .isEqualTo(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);
    }

    @Test
    void recordHostMdm_olderOrReplayedRow_changesNothing() {
        // setup
        recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledAt(NOW));
        HostMdmFacts older = HostMdmFacts.builder().enrolled(false).mdmName("").fleetUpdatedAt(EARLIER).build();

        // execution
        boolean olderRecorded = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, older);
        boolean replayed = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledAt(NOW));

        // verifications
        assertThat(olderRecorded).isFalse();
        assertThat(replayed).isFalse();
        assertThat(stored().getMdmEnrollment().getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
    }

    @Test
    void recordHostMdm_deletedMachine_changesNothing() {
        // setup
        mongoTemplate.updateFirst(Query.query(Criteria.where("machineId").is(MACHINE_ID)),
                new Update().set("status", DeviceStatus.DELETED.name()), Machine.class);

        // execution
        boolean recorded = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledAt(NOW));

        // verifications
        assertThat(recorded).isFalse();
        assertThat(stored().getMdmEnrollment()).isNull();
    }

    @Test
    void recordHostMdm_anotherTenantsMachine_changesNothing() {
        boolean recorded = recorder.recordHostMdm(OTHER_TENANT_ID, MACHINE_ID, enrolledAt(NOW));

        assertThat(recorded).isFalse();
        assertThat(stored().getMdmEnrollment()).isNull();
    }

    @Test
    void recordDiskEncryption_keyStoredThenRowDeleted_keepsBitLockerAndClearsTheKey() {
        // setup
        recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledAt(EARLIER));
        HostDiskEncryptionFacts keyStored = HostDiskEncryptionFacts.builder()
                .required(true).clientError("").keyStoredAt(EARLIER)
                .keyProtectorId("{0D1A2B3C-0000-4000-8000-000000000001}").fleetUpdatedAt(EARLIER).build();
        HostDiskEncryptionFacts deleted = HostDiskEncryptionFacts.builder()
                .required(true).keyStoredAt(EARLIER).fleetUpdatedAt(NOW).removed(true).build();

        // execution
        boolean stored = recorder.recordDiskEncryption(TENANT_ID, MACHINE_ID, keyStored);
        DeviceDiskEncryption afterKey = stored().getDiskEncryption();
        boolean removed = recorder.recordDiskEncryption(TENANT_ID, MACHINE_ID, deleted);

        // verifications
        assertThat(stored).isTrue();
        assertThat(afterKey.isRequired()).isTrue();
        assertThat(afterKey.isRecoveryKeyStored()).isTrue();
        assertThat(afterKey.getRecoveryKeyStoredAt()).isEqualTo(EARLIER);
        assertThat(afterKey.getKeyProtectorId()).isEqualTo("{0D1A2B3C-0000-4000-8000-000000000001}");
        assertThat(afterKey.getError()).isNull();
        assertThat(afterKey.getBitLockerOn()).isTrue();
        assertThat(removed).isTrue();
        DeviceDiskEncryption afterDelete = stored().getDiskEncryption();
        assertThat(afterDelete.isRequired()).isFalse();
        assertThat(afterDelete.isRecoveryKeyStored()).isFalse();
        assertThat(afterDelete.getKeyProtectorId()).isNull();
        assertThat(afterDelete.getBitLockerOn()).isTrue();
    }

    private static HostMdmFacts enrolledAt(Instant at) {
        return HostMdmFacts.builder()
                .enrolled(true).mdmName("Fleet").editionId("Professional").enrollError("")
                .bitLockerConversionStatus(2).bitLockerProtectionStatus(1)
                .lastCheckInAt(at).fleetUpdatedAt(at)
                .build();
    }

    private Machine stored() {
        return machines.findByMachineId(MACHINE_ID).orElseThrow();
    }
}
