package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS;
import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_PAUSED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_ENCRYPTED;
import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.IN_ORGANIZATION;

// of(Machine) and in(state) are the same rules for one PC and as a query; DiskEncryptionDeviceRepositoryIT keeps them equal
public final class DiskEncryptionStates {

    public static final Set<DiskEncryptionState> IN_MDM = EnumSet.complementOf(EnumSet.of(DiskEncryptionState.NOT_MANAGED));

    private static final String TENANT_ID = "tenantId";
    private static final String OS_TYPE = "osType";
    private static final String STATUS = "status";
    private static final String ENROLLMENT_STATE = "mdmEnrollment.state";
    private static final String WIPE_STATE = "wipe.state";
    private static final String REQUIRED = "diskEncryption.required";
    private static final String ERROR = "diskEncryption.error";
    private static final String CONVERSION_STATUS = "diskEncryption.conversionStatus";
    private static final String RECOVERY_KEY_STORED = "diskEncryption.recoveryKeyStored";
    private static final Set<BitLockerConversionStatus> ENCRYPTING = EnumSet.of(ENCRYPTION_IN_PROGRESS, ENCRYPTION_PAUSED);
    private static final Set<BitLockerConversionStatus> STARTED = EnumSet.of(FULLY_ENCRYPTED, ENCRYPTION_IN_PROGRESS,
            ENCRYPTION_PAUSED);

    private DiskEncryptionStates() {
    }

    public static DiskEncryptionState of(Machine machine) {
        if (!isInMdm(machine)) {
            return DiskEncryptionState.NOT_MANAGED;
        }
        DeviceDiskEncryption encryption = machine.getDiskEncryption();
        if (encryption == null || !encryption.isRequired()) {
            return DiskEncryptionState.NOT_REQUIRED;
        }
        BitLockerConversionStatus conversion = encryption.getConversionStatus();
        boolean fullyEncrypted = conversion == FULLY_ENCRYPTED;
        if (fullyEncrypted && encryption.isRecoveryKeyStored()) {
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

    public static boolean isInMdm(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS
                && IN_ORGANIZATION.contains(machine.getStatus())
                && machine.isMdmManaged()
                && !machine.isWiped();
    }

    public static Criteria inMdm(String tenantId) {
        return Criteria.where(TENANT_ID).is(tenantId)
                .and(OS_TYPE).is(OsType.WINDOWS.name())
                .and(STATUS).in(names(IN_ORGANIZATION))
                .and(ENROLLMENT_STATE).is(DeviceMdmEnrollmentState.MANAGED.name())
                .and(WIPE_STATE).ne(DeviceWipeState.WIPED.name());
    }

    public static Criteria in(DiskEncryptionState state) {
        return switch (state) {
            case ENCRYPTED -> fullyEncryptedWithKey();
            case FAILED -> new Criteria().andOperator(required(), Criteria.where(ERROR).ne(null),
                    new Criteria().norOperator(fullyEncryptedWithKey()));
            case ENCRYPTING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).in(names(ENCRYPTING)));
            case VERIFYING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).is(FULLY_ENCRYPTED.name()),
                    Criteria.where(RECOVERY_KEY_STORED).ne(true));
            case PENDING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).nin(names(STARTED)));
            case NOT_REQUIRED -> Criteria.where(REQUIRED).ne(true);
            case NOT_MANAGED -> throw new IllegalArgumentException("A PC outside MDM has no disk encryption state to query");
        };
    }

    private static Criteria fullyEncryptedWithKey() {
        return new Criteria().andOperator(required(),
                Criteria.where(CONVERSION_STATUS).is(FULLY_ENCRYPTED.name()),
                Criteria.where(RECOVERY_KEY_STORED).is(true));
    }

    private static Criteria required() {
        return Criteria.where(REQUIRED).is(true);
    }

    private static Criteria noError() {
        return Criteria.where(ERROR).is(null);
    }

    private static List<String> names(Collection<? extends Enum<?>> values) {
        return values.stream().map(Enum::name).toList();
    }
}
