package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static com.openframe.data.document.device.BitLockerConversionStatus.DECRYPTION_IN_PROGRESS;
import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS;
import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_PAUSED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_DECRYPTED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_ENCRYPTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiskEncryptionStatesTest {

    private static final Instant EARLIER = Instant.parse("2026-12-14T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Test
    void of_requiredAndFullyEncryptedWithKeyStored_encryptedEvenWithAnOldError() {
        Machine machine = managed(encryption(true, FULLY_ENCRYPTED, true, "TPM not found"));

        assertThat(DiskEncryptionStates.of(machine)).isEqualTo(DiskEncryptionState.ENCRYPTED);
        assertThat(DiskEncryptionStates.errorOf(machine)).isEmpty();
    }

    @Test
    void of_requiredWithAnError_failedWithTheError() {
        Machine machine = managed(encryption(true, FULLY_DECRYPTED, false, "TPM not found"));

        assertThat(DiskEncryptionStates.of(machine)).isEqualTo(DiskEncryptionState.FAILED);
        assertThat(DiskEncryptionStates.errorOf(machine)).contains("TPM not found");
    }

    @Test
    void of_requiredAndEncryptingOrPaused_encrypting() {
        assertThat(DiskEncryptionStates.of(managed(encryption(true, ENCRYPTION_IN_PROGRESS, false, null))))
                .isEqualTo(DiskEncryptionState.ENCRYPTING);
        assertThat(DiskEncryptionStates.of(managed(encryption(true, ENCRYPTION_PAUSED, false, null))))
                .isEqualTo(DiskEncryptionState.ENCRYPTING);
    }

    @Test
    void of_requiredAndFullyEncryptedWithoutKey_verifying() {
        Machine machine = managed(encryption(true, FULLY_ENCRYPTED, false, null));

        assertThat(DiskEncryptionStates.of(machine)).isEqualTo(DiskEncryptionState.VERIFYING);
    }

    @Test
    void of_requiredAndNotStartedOrDecrypting_pending() {
        assertThat(DiskEncryptionStates.of(managed(encryption(true, null, false, null))))
                .isEqualTo(DiskEncryptionState.PENDING);
        assertThat(DiskEncryptionStates.of(managed(encryption(true, FULLY_DECRYPTED, false, null))))
                .isEqualTo(DiskEncryptionState.PENDING);
        assertThat(DiskEncryptionStates.of(managed(encryption(true, DECRYPTION_IN_PROGRESS, true, null))))
                .isEqualTo(DiskEncryptionState.PENDING);
    }

    @Test
    void of_notRequiredOrNeverReported_notRequired() {
        assertThat(DiskEncryptionStates.of(managed(encryption(false, FULLY_ENCRYPTED, true, null))))
                .isEqualTo(DiskEncryptionState.NOT_REQUIRED);
        assertThat(DiskEncryptionStates.of(managed(null))).isEqualTo(DiskEncryptionState.NOT_REQUIRED);
    }

    @Test
    void of_pcOutsideMdm_notManaged() {
        Machine pending = managed(encryption(true, FULLY_ENCRYPTED, true, null));
        pending.getMdmEnrollment().setState(DeviceMdmEnrollmentState.PENDING);
        Machine archived = managed(encryption(true, FULLY_ENCRYPTED, true, null));
        archived.setStatus(DeviceStatus.ARCHIVED);
        Machine wiped = managed(encryption(true, FULLY_ENCRYPTED, true, null));
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());
        Machine mac = managed(encryption(true, FULLY_ENCRYPTED, true, null));
        mac.setOsType(OsType.MAC_OS);
        Machine neverEnrolled = managed(encryption(true, FULLY_ENCRYPTED, true, null));
        neverEnrolled.setMdmEnrollment(null);

        assertThat(DiskEncryptionStates.of(pending)).isEqualTo(DiskEncryptionState.NOT_MANAGED);
        assertThat(DiskEncryptionStates.of(archived)).isEqualTo(DiskEncryptionState.NOT_MANAGED);
        assertThat(DiskEncryptionStates.of(wiped)).isEqualTo(DiskEncryptionState.NOT_MANAGED);
        assertThat(DiskEncryptionStates.of(mac)).isEqualTo(DiskEncryptionState.NOT_MANAGED);
        assertThat(DiskEncryptionStates.of(neverEnrolled)).isEqualTo(DiskEncryptionState.NOT_MANAGED);
    }

    @Test
    void updatedAt_theLaterOfTheEnrollmentAndRequirementRows() {
        DeviceDiskEncryption encryption = encryption(true, FULLY_ENCRYPTED, true, null);
        encryption.setRequirementUpdatedAt(EARLIER);
        Machine machine = managed(encryption);
        machine.getMdmEnrollment().setFleetUpdatedAt(NOW);

        assertThat(DiskEncryptionStates.updatedAt(machine)).contains(NOW);
        assertThat(DiskEncryptionStates.updatedAt(new Machine())).isEmpty();
    }

    @Test
    void in_notManaged_refused() {
        assertThatThrownBy(() -> DiskEncryptionStates.in(DiskEncryptionState.NOT_MANAGED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Machine managed(DeviceDiskEncryption encryption) {
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(DeviceStatus.ONLINE);
        DeviceMdmEnrollment enrollment = new DeviceMdmEnrollment();
        enrollment.setState(DeviceMdmEnrollmentState.MANAGED);
        machine.setMdmEnrollment(enrollment);
        machine.setDiskEncryption(encryption);
        return machine;
    }

    private static DeviceDiskEncryption encryption(boolean required, BitLockerConversionStatus conversion,
                                                   boolean keyStored, String error) {
        return DeviceDiskEncryption.builder()
                .required(required)
                .conversionStatus(conversion)
                .recoveryKeyStored(keyStored)
                .error(error)
                .build();
    }
}
