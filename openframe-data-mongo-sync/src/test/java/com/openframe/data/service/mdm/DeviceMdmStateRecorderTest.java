package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceMdmStateRecorderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Mock private MachineRepository machines;
    @Mock private MachineWriter machineWriter;

    @Captor private ArgumentCaptor<Criteria> guard;
    @Captor private ArgumentCaptor<MachineUpdate> update;

    @InjectMocks
    private DeviceMdmStateRecorder recorder;

    @Test
    void recordHostMdm_noMachineOfTheTenant_writesNothing() {
        when(machines.findMdmEnrollmentByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        boolean recorded = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledInFleet());

        assertThat(recorded).isFalse();
        verifyNoInteractions(machineWriter);
    }

    @Test
    void recordHostMdm_newerRow_writesTheEnrollmentAndBitLockerOnlyOverAnOlderRow() {
        when(machines.findMdmEnrollmentByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), guard.capture(), update.capture())).thenReturn(written());

        boolean recorded = recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledInFleet());

        assertThat(recorded).isTrue();
        Machine machine = applied();
        assertThat(machine.getMdmEnrollment().getState()).isEqualTo(DeviceMdmEnrollmentState.MANAGED);
        assertThat(machine.getMdmEnrollment().getEnrolledAt()).isEqualTo(NOW);
        assertThat(machine.getDiskEncryption().getBitLockerOn()).isTrue();
        assertThat(machine.getDiskEncryption().getConversionStatus())
                .isEqualTo(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS);
        assertOnlyOverAnOlderRowOfTheTenantWhileNotDeleted("mdmEnrollment.fleetUpdatedAt");
    }

    @Test
    void recordHostMdm_olderRow_isNotRecorded() {
        when(machines.findMdmEnrollmentByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.empty());

        assertThat(recorder.recordHostMdm(TENANT_ID, MACHINE_ID, enrolledInFleet())).isFalse();
    }

    @Test
    void recordDiskEncryption_storedKey_writesTheRequirementAndTheKeyOnlyOverAnOlderRow() {
        when(machineWriter.update(eq(MACHINE_ID), guard.capture(), update.capture())).thenReturn(written());
        HostDiskEncryptionFacts facts = HostDiskEncryptionFacts.builder()
                .required(true)
                .clientError(" TPM not ready ")
                .keyStoredAt(NOW)
                .keyProtectorId("{A1B2}")
                .fleetUpdatedAt(NOW)
                .build();

        boolean recorded = recorder.recordDiskEncryption(TENANT_ID, MACHINE_ID, facts);

        assertThat(recorded).isTrue();
        Machine machine = applied();
        assertThat(machine.getDiskEncryption().isRequired()).isTrue();
        assertThat(machine.getDiskEncryption().getError()).isEqualTo("TPM not ready");
        assertThat(machine.getDiskEncryption().isRecoveryKeyStored()).isTrue();
        assertThat(machine.getDiskEncryption().getRecoveryKeyStoredAt()).isEqualTo(NOW);
        assertThat(machine.getDiskEncryption().getKeyProtectorId()).isEqualTo("{A1B2}");
        assertThat(machine.getDiskEncryption().getRequirementUpdatedAt()).isEqualTo(NOW);
        assertOnlyOverAnOlderRowOfTheTenantWhileNotDeleted("diskEncryption.requirementUpdatedAt");
    }

    @Test
    void recordDiskEncryption_olderRow_isNotRecorded() {
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.empty());
        HostDiskEncryptionFacts removed = HostDiskEncryptionFacts.builder().removed(true).fleetUpdatedAt(NOW).build();

        assertThat(recorder.recordDiskEncryption(TENANT_ID, MACHINE_ID, removed)).isFalse();
    }

    private static HostMdmFacts enrolledInFleet() {
        return HostMdmFacts.builder()
                .enrolled(true)
                .mdmName("Fleet")
                .editionId("Professional")
                .bitLockerProtectionStatus(1)
                .bitLockerConversionStatus(2)
                .fleetUpdatedAt(NOW)
                .build();
    }

    private static Optional<MachineWriteResult> written() {
        return Optional.of(new MachineWriteResult(new Machine(), new Machine()));
    }

    private Machine applied() {
        Machine machine = new Machine();
        update.getValue().applyTo(machine);
        return machine;
    }

    private void assertOnlyOverAnOlderRowOfTheTenantWhileNotDeleted(String path) {
        List<Object> conditions = guard.getValue().getCriteriaObject().getList("$and", Object.class);
        assertThat(conditions).containsExactly(
                new Document("tenantId", TENANT_ID).append("status", new Document("$ne", "DELETED")),
                new Document("$or", List.of(new Document(path, null), new Document(path, new Document("$lt", NOW)))));
    }
}
