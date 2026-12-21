package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsUpdateHistoryRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.rmm.ScheduleMutationTransaction;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION;
import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Import({DeletedMachineCleanup.class, ScheduleMutationTransaction.class})
@MockitoBean(types = {ScriptScheduleMachineAssignedRepository.class, ScriptScheduleRepository.class,
        DeviceOnlineDispatchRepository.class, SoftwareScheduleMachineAssignedRepository.class, SoftwareScheduleRepository.class,
        SoftwareScheduleOnlineDispatchRepository.class, DeviceSoftwareRepository.class, SoftwareProjectionTrigger.class,
        DeviceOsStateRepository.class, DeviceOsPendingUpdateRepository.class, DeviceOsUpdateHistoryRepository.class,
        OsUpdateOnDeviceRepository.class, MdmDeviceEventRepository.class, WindowsProfileDeviceStatusRepository.class,
        FleetHostDeletionRequests.class})
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@Execution(CONCURRENT)
class DeviceMdmStateRecorderIT {

    private static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7")).withReplicaSet();
    private static final String MACHINE_ID_FIELD = "machineId";
    private static final String TENANT_ID = "tenant-mdm-state-it";
    private static final String OTHER_TENANT_ID = "tenant-mdm-state-it-other";
    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    private final String machineId = UUID.randomUUID().toString();

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineWriter machineWriter;

    @Autowired
    private MachineRepository machines;

    @Autowired
    private DeletedMachineCleanup cleanup;

    private DeviceMdmStateRecorder recorder;

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", DeviceMdmStateRecorderIT::mongoUri);
    }

    private static synchronized String mongoUri() {
        String external = System.getProperty("mongo.external.uri");
        if (external != null) {
            return external;
        }
        if (!MONGO.isRunning()) {
            MONGO.start();
        }
        return MONGO.getReplicaSetUrl();
    }

    @AfterAll
    static void stopMongo() {
        MONGO.stop();
    }

    @BeforeEach
    void setUp() {
        recorder = new DeviceMdmStateRecorder(machines, machineWriter);
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setStatus(DeviceStatus.ONLINE);
        mongoTemplate.save(machine);
    }

    @AfterEach
    void cleanUp() {
        mongoTemplate.remove(Query.query(Criteria.where(MACHINE_ID_FIELD).is(machineId)), Machine.class);
    }

    @Test
    void recordHostMdm_enrolledWithBitLockerEncrypting_storesEnrollmentAndBitLocker() {
        // execution
        boolean recorded = recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW));

        // verifications
        assertThat(recorded).isTrue();
        Machine machine = stored();
        assertThat(machine.isMdmManaged()).isTrue();
        assertThat(machine.getMdmEnrollment().getEnrolledAt()).isEqualTo(NOW);
        assertThat(machine.getDiskEncryption().getBitLockerOn()).isTrue();
        assertThat(machine.getDiskEncryption().getConversionStatus())
                .isEqualTo(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);
    }

    @ParameterizedTest
    @EnumSource(EventOrder.class)
    void recordMdmState_legacyBsonNull_restoresBothSourcesInEitherOrder(EventOrder order) {
        // setup
        storeDiskEncryptionShape(null);
        HostDiskEncryptionFacts encryption = HostDiskEncryptionFacts.builder()
                .required(true).keyStoredAt(NOW).fleetUpdatedAt(NOW).build();

        // execution
        List<Boolean> recorded = recordFactsInOrder(encryption, order);

        // verifications
        assertThat(recorded).containsExactly(true, true);
        Machine machine = stored();
        assertThat(machine.isMdmManaged()).isTrue();
        assertThat(machine.getDiskEncryption().getBitLockerOn()).isTrue();
        assertThat(machine.getDiskEncryption().isRequired()).isTrue();
        assertThat(machine.getDiskEncryption().getRecoveryKeyStoredAt()).isEqualTo(NOW);
    }

    @Test
    void deleteThenReenroll_sameDevice_storesFreshBitLockerState() {
        // setup
        assertThat(recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(EARLIER))).isTrue();
        Machine original = stored();

        // execution
        Machine deleted = cleanup.markDeleted(original).machine();
        Document deletedDocument = storedDocument();
        cleanup.reenrollDeleted(deleted, machineUpdate().set(STATUS, DeviceStatus.ONLINE));
        boolean recorded = recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW));

        // verifications
        assertThat(deleted.getStatus()).isEqualTo(DeviceStatus.DELETED);
        assertThat(deletedDocument).doesNotContainKey(DISK_ENCRYPTION.path());
        assertThat(recorded).isTrue();
        Machine reenrolled = stored();
        assertThat(reenrolled.getId()).isEqualTo(original.getId());
        assertThat(reenrolled.isMdmManaged()).isTrue();
        assertThat(reenrolled.getDiskEncryption().getBitLockerOn()).isTrue();
    }

    @Test
    void recordHostMdm_invalidArrayWithNull_preservesTheValueAndReportsTheFailure() {
        // setup
        List<?> invalidEncryption = singletonList(null);
        storeDiskEncryptionShape(invalidEncryption);
        assertThat(storedDocument()).containsEntry(DISK_ENCRYPTION.path(), invalidEncryption);

        // execution
        assertThatThrownBy(() -> recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW)))
                .isInstanceOf(UncategorizedMongoDbException.class)
                .hasMessageContaining("PathNotViable");

        // verifications
        assertThat(storedDocument()).containsEntry(DISK_ENCRYPTION.path(), invalidEncryption);
    }

    @Test
    void recordHostMdm_olderOrReplayedRow_changesNothing() {
        // setup
        recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW));
        HostMdmFacts older = HostMdmFacts.builder().enrolled(false).mdmName("").fleetUpdatedAt(EARLIER).build();

        // execution
        boolean olderRecorded = recorder.recordHostMdm(TENANT_ID, machineId, older);
        boolean replayed = recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW));

        // verifications
        assertThat(olderRecorded).isFalse();
        assertThat(replayed).isFalse();
        assertThat(stored().getMdmEnrollment().getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
    }

    @Test
    void recordHostMdm_deletedMachine_changesNothing() {
        // setup
        mongoTemplate.updateFirst(Query.query(Criteria.where(MACHINE_ID_FIELD).is(machineId)),
                new Update().set("status", DeviceStatus.DELETED.name()), Machine.class);

        // execution
        boolean recorded = recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW));

        // verifications
        assertThat(recorded).isFalse();
        assertThat(stored().getMdmEnrollment()).isNull();
    }

    @Test
    void recordHostMdm_anotherTenantsMachine_changesNothing() {
        boolean recorded = recorder.recordHostMdm(OTHER_TENANT_ID, machineId, enrolledAt(NOW));

        assertThat(recorded).isFalse();
        assertThat(stored().getMdmEnrollment()).isNull();
    }

    @Test
    void recordDiskEncryption_keyStoredThenRowDeleted_keepsBitLockerAndClearsTheKey() {
        // setup
        recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(EARLIER));
        HostDiskEncryptionFacts keyStored = HostDiskEncryptionFacts.builder()
                .required(true).clientError("").keyStoredAt(EARLIER)
                .keyProtectorId("{0D1A2B3C-0000-4000-8000-000000000001}").fleetUpdatedAt(EARLIER).build();
        HostDiskEncryptionFacts deleted = HostDiskEncryptionFacts.builder()
                .required(true).keyStoredAt(EARLIER).fleetUpdatedAt(NOW).removed(true).build();

        // execution
        boolean stored = recorder.recordDiskEncryption(TENANT_ID, machineId, keyStored);
        DeviceDiskEncryption afterKey = stored().getDiskEncryption();
        boolean removed = recorder.recordDiskEncryption(TENANT_ID, machineId, deleted);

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

    private List<Boolean> recordFactsInOrder(HostDiskEncryptionFacts encryption, EventOrder order) {
        if (order == EventOrder.DISK_ENCRYPTION_FIRST) {
            return List.of(recorder.recordDiskEncryption(TENANT_ID, machineId, encryption),
                    recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW)));
        }
        return List.of(recorder.recordHostMdm(TENANT_ID, machineId, enrolledAt(NOW)),
                recorder.recordDiskEncryption(TENANT_ID, machineId, encryption));
    }

    private void storeDiskEncryptionShape(Object value) {
        mongoTemplate.getCollection(mongoTemplate.getCollectionName(Machine.class))
                .updateOne(new Document(MACHINE_ID_FIELD, machineId),
                        new Document("$set", new Document(DISK_ENCRYPTION.path(), value)));
    }

    private Document storedDocument() {
        return mongoTemplate.getCollection(mongoTemplate.getCollectionName(Machine.class))
                .find(new Document(MACHINE_ID_FIELD, machineId)).first();
    }

    private static HostMdmFacts enrolledAt(Instant at) {
        return HostMdmFacts.builder()
                .enrolled(true).mdmName("Fleet").editionId("Professional").enrollError("")
                .bitLockerConversionStatus(2).bitLockerProtectionStatus(1)
                .lastCheckInAt(at).fleetUpdatedAt(at)
                .build();
    }

    private Machine stored() {
        return machines.findByMachineId(machineId).orElseThrow();
    }

    private enum EventOrder {
        HOST_MDM_FIRST,
        DISK_ENCRYPTION_FIRST
    }
}
