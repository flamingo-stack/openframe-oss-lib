package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import lombok.experimental.UtilityClass;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS;
import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_PAUSED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_ENCRYPTED;

@UtilityClass
public class DiskEncryptionStates {

    public static final Set<DiskEncryptionState> IN_MDM = EnumSet.complementOf(EnumSet.of(DiskEncryptionState.NOT_MANAGED));

    private static final Set<BitLockerConversionStatus> ENCRYPTING = EnumSet.of(ENCRYPTION_IN_PROGRESS, ENCRYPTION_PAUSED);

    public static DiskEncryptionState of(Machine machine) {
        if (!MdmMachines.isInMdm(machine)) {
            return DiskEncryptionState.NOT_MANAGED;
        }
        DeviceDiskEncryption encryption = machine.getDiskEncryption();
        if (encryption == null || !encryption.isRequired()) {
            return DiskEncryptionState.NOT_REQUIRED;
        }
        BitLockerConversionStatus conversion = encryption.getConversionStatus();
        boolean fullyEncrypted = conversion == FULLY_ENCRYPTED;
        // Fleet stores a Mac's key only while its disk is encrypted; a Mac reports no conversion status
        boolean encrypted = machine.isMac() || fullyEncrypted;
        if (encrypted && encryption.isRecoveryKeyStored()) {
            return DiskEncryptionState.ENCRYPTED;
        }
        if (encryption.getError() != null) {
            return DiskEncryptionState.FAILED;
        }
        if (ENCRYPTING.contains(conversion)) {
            return DiskEncryptionState.ENCRYPTING;
        }
        return fullyEncrypted ? DiskEncryptionState.VERIFYING : DiskEncryptionState.PENDING;
    }

    public static Optional<String> errorOf(Machine machine) {
        DiskEncryptionState state = of(machine);
        if (state != DiskEncryptionState.FAILED) {
            return Optional.empty();
        }
        return Optional.ofNullable(machine.getDiskEncryption().getError());
    }

    public static Optional<Instant> updatedAt(Machine machine) {
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment();
        DeviceDiskEncryption encryption = machine.getDiskEncryption();
        Instant enrollmentUpdatedAt = enrollment == null ? null : enrollment.getFleetUpdatedAt();
        Instant requirementUpdatedAt = encryption == null ? null : encryption.getRequirementUpdatedAt();
        return Stream.of(enrollmentUpdatedAt, requirementUpdatedAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder());
    }
}
