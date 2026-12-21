package com.openframe.data.service.mdm;

import com.mongodb.MongoException;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineField;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_BITLOCKER_ON;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_CONVERSION_STATUS;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_ERROR;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_KEY_PROTECTOR_ID;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_RECOVERY_KEY_STORED;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_RECOVERY_KEY_STORED_AT;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_REQUIRED;
import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT;
import static com.openframe.data.service.machine.MachineFields.MDM_ENROLLMENT;
import static com.openframe.data.service.machine.MachineFields.MDM_ENROLLMENT_FLEET_UPDATED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static org.springframework.data.mongodb.core.aggregation.ComparisonOperators.Eq.valueOf;
import static org.springframework.data.mongodb.core.aggregation.DataTypeOperators.Type.typeOf;

/** Records the latest Fleet enrollment and disk encryption state for a device. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceMdmStateRecorder {

    private static final String TENANT_ID_FIELD = "tenantId";
    private static final String STATUS_FIELD = "status";
    private static final int PATH_NOT_VIABLE = 28;
    private static final String BSON_NULL_TYPE = "null";

    private final MachineRepository machines;
    private final MachineWriter machineWriter;

    public boolean recordHostMdm(String tenantId, String machineId, HostMdmFacts facts) {
        return machines.findMdmEnrollmentByTenantIdAndMachineId(tenantId, machineId)
                .map(machine -> Optional.ofNullable(machine.getMdmEnrollment()).orElseGet(DeviceMdmEnrollment::new))
                .map(current -> recordHostMdm(tenantId, machineId, current.after(facts), facts))
                .orElseGet(() -> {
                    log.info("No machineId={} of tenantId={} for its Fleet MDM state", machineId, tenantId);
                    return false;
                });
    }

    private boolean recordHostMdm(String tenantId, String machineId, DeviceMdmEnrollment enrollment,
                                  HostMdmFacts facts) {
        MachineUpdate update = machineUpdate()
                .set(MDM_ENROLLMENT, enrollment)
                .set(DISK_ENCRYPTION_BITLOCKER_ON, facts.bitLockerOn().orElse(null))
                .set(DISK_ENCRYPTION_CONVERSION_STATUS, facts.conversionStatus().orElse(null));
        Instant fleetUpdatedAt = facts.getFleetUpdatedAt();
        boolean recorded = updateIfNewer(tenantId, machineId, MDM_ENROLLMENT_FLEET_UPDATED_AT, fleetUpdatedAt, update);
        if (recorded) {
            log.info("MDM state of machineId={} tenantId={} is {}", machineId, tenantId, enrollment.getState());
        }
        return recorded;
    }

    public boolean recordDiskEncryption(String tenantId, String machineId, HostDiskEncryptionFacts facts) {
        Optional<Instant> keyStoredAt = facts.recoveryKeyStoredAt();
        Instant fleetUpdatedAt = facts.getFleetUpdatedAt();
        MachineUpdate update = machineUpdate()
                .set(DISK_ENCRYPTION_REQUIRED, facts.encryptionRequired())
                .set(DISK_ENCRYPTION_ERROR, facts.error().orElse(null))
                .set(DISK_ENCRYPTION_RECOVERY_KEY_STORED, keyStoredAt.isPresent())
                .set(DISK_ENCRYPTION_RECOVERY_KEY_STORED_AT, keyStoredAt.orElse(null))
                .set(DISK_ENCRYPTION_KEY_PROTECTOR_ID, facts.recoveryKeyId().orElse(null))
                .set(DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT, fleetUpdatedAt);
        boolean recorded = updateIfNewer(tenantId, machineId, DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT, fleetUpdatedAt,
                update);
        if (recorded) {
            log.info("Disk encryption of machineId={} tenantId={}: required={}, recoveryKeyStored={}", machineId,
                    tenantId, facts.encryptionRequired(), keyStoredAt.isPresent());
        }
        return recorded;
    }

    private boolean updateIfNewer(String tenantId, String machineId, MachineField<Instant> fleetUpdatedAt, Instant at,
                                  MachineUpdate update) {
        String path = fleetUpdatedAt.path();
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId).and(STATUS_FIELD).ne(DeviceStatus.DELETED.name());
        Criteria older = new Criteria().orOperator(Criteria.where(path).is(null), Criteria.where(path).lt(at));
        Criteria guard = new Criteria().andOperator(tenant, older);
        try {
            return machineWriter.update(machineId, guard, update).isPresent();
        } catch (UncategorizedMongoDbException failure) {
            return retryAfterClearingNullDiskEncryption(machineId, guard, update, failure);
        }
    }

    private boolean retryAfterClearingNullDiskEncryption(String machineId, Criteria guard, MachineUpdate update,
                                                         UncategorizedMongoDbException failure) {
        if (!isPathNotViable(failure)) {
            throw failure;
        }
        // Older device deletions stored a BSON null parent, which MongoDB cannot update through dotted paths.
        Criteria nullDiskEncryption = Criteria.expr(valueOf(typeOf(DISK_ENCRYPTION.path())).equalToValue(BSON_NULL_TYPE));
        Criteria repairable = new Criteria().andOperator(guard, nullDiskEncryption);
        machineWriter.update(machineId, repairable, machineUpdate().unset(DISK_ENCRYPTION));
        return machineWriter.update(machineId, guard, update).isPresent();
    }

    private static boolean isPathNotViable(UncategorizedMongoDbException failure) {
        return failure.getMostSpecificCause() instanceof MongoException cause && cause.getCode() == PATH_NOT_VIABLE;
    }
}
