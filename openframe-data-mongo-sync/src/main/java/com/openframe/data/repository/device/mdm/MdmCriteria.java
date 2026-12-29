package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.mdm.MdmMachines;
import lombok.experimental.UtilityClass;
import org.springframework.data.mongodb.core.query.Criteria;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS;
import static com.openframe.data.document.device.BitLockerConversionStatus.ENCRYPTION_PAUSED;
import static com.openframe.data.document.device.BitLockerConversionStatus.FULLY_ENCRYPTED;
import static com.openframe.data.service.mdm.WindowsDiskEncryptionHosts.IN_ORGANIZATION;

@UtilityClass
public class MdmCriteria {

    private static final String TENANT_ID = "tenantId";
    private static final String OS_TYPE = "osType";
    private static final String STATUS = "status";
    private static final String ENROLLMENT_STATE = "mdmEnrollment.state";
    private static final String WIPE_STATE = "wipe.state";
    private static final String REQUIRED = "diskEncryption.required";
    private static final String ERROR = "diskEncryption.error";
    private static final String CONVERSION_STATUS = "diskEncryption.conversionStatus";
    private static final String RECOVERY_KEY_STORED = "diskEncryption.recoveryKeyStored";
    private static final List<String> OS_TYPE_NAMES = names(MdmMachines.OS_TYPES);
    private static final List<String> IN_ORGANIZATION_NAMES = names(IN_ORGANIZATION);
    private static final Set<BitLockerConversionStatus> ENCRYPTING = EnumSet.of(ENCRYPTION_IN_PROGRESS, ENCRYPTION_PAUSED);
    private static final Set<BitLockerConversionStatus> STARTED = EnumSet.of(FULLY_ENCRYPTED, ENCRYPTION_IN_PROGRESS,
            ENCRYPTION_PAUSED);

    public static Criteria windowsInMdm(String tenantId) {
        Criteria windows = Criteria.where(TENANT_ID).is(tenantId).and(OS_TYPE).is(OsType.WINDOWS.name());
        return enrolled(windows);
    }

    public static Criteria inMdm() {
        Criteria anyOsType = Criteria.where(OS_TYPE).in(OS_TYPE_NAMES);
        return enrolled(anyOsType);
    }

    public static Criteria inDiskEncryption(Collection<DiskEncryptionState> states) {
        List<Criteria> any = new ArrayList<>();
        Criteria[] managed = states.stream()
                .filter(state -> state != DiskEncryptionState.NOT_MANAGED)
                .map(MdmCriteria::diskEncryptionIn)
                .toArray(Criteria[]::new);
        if (managed.length > 0) {
            Criteria anyManaged = new Criteria().orOperator(managed);
            any.add(new Criteria().andOperator(inMdm(), anyManaged));
        }
        if (states.contains(DiskEncryptionState.NOT_MANAGED)) {
            any.add(new Criteria().norOperator(inMdm()));
        }
        return any.size() == 1 ? any.getFirst() : new Criteria().orOperator(any);
    }

    private static Criteria enrolled(Criteria scope) {
        return scope.and(STATUS).in(IN_ORGANIZATION_NAMES)
                .and(ENROLLMENT_STATE).is(DeviceMdmEnrollmentState.MANAGED.name())
                .and(WIPE_STATE).ne(DeviceWipeState.WIPED.name());
    }

    private static Criteria diskEncryptionIn(DiskEncryptionState state) {
        return switch (state) {
            case ENCRYPTED -> encryptedWithKey();
            case FAILED -> new Criteria().andOperator(required(), Criteria.where(ERROR).ne(null),
                    new Criteria().norOperator(encryptedWithKey()));
            case ENCRYPTING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).in(names(ENCRYPTING)),
                    new Criteria().norOperator(encryptedWithKey()));
            case VERIFYING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).is(FULLY_ENCRYPTED.name()),
                    Criteria.where(RECOVERY_KEY_STORED).ne(true));
            case PENDING -> new Criteria().andOperator(required(), noError(),
                    Criteria.where(CONVERSION_STATUS).nin(names(STARTED)),
                    new Criteria().norOperator(encryptedWithKey()));
            case NOT_REQUIRED -> Criteria.where(REQUIRED).ne(true);
            case NOT_MANAGED -> throw new IllegalArgumentException("A device outside MDM has no disk encryption state to query");
        };
    }

    private static Criteria encryptedWithKey() {
        Criteria encrypted = new Criteria().orOperator(
                Criteria.where(OS_TYPE).is(OsType.MAC_OS.name()),
                Criteria.where(CONVERSION_STATUS).is(FULLY_ENCRYPTED.name()));
        return new Criteria().andOperator(required(), encrypted, Criteria.where(RECOVERY_KEY_STORED).is(true));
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
