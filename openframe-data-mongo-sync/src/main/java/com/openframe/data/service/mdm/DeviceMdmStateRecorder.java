package com.openframe.data.service.mdm;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.HostDiskEncryptionFacts;
import com.openframe.data.document.device.mdm.HostMdmFacts;
import com.openframe.data.service.machine.MachineField;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;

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
import static org.apache.commons.lang3.StringUtils.trimToNull;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceMdmStateRecorder {

    private static final String TENANT_ID_FIELD = "tenantId";
    private static final String MACHINE_ID_FIELD = "machineId";
    private static final String MDM_ENROLLMENT_FIELD = "mdmEnrollment";

    private final MongoTemplate mongoTemplate;
    private final MachineWriter machineWriter;

    public boolean recordHostMdm(String tenantId, String machineId, HostMdmFacts facts) {
        Machine machine = findOfTenant(tenantId, machineId);
        if (machine == null) {
            log.info("No machineId={} of tenantId={} for its Fleet MDM state", machineId, tenantId);
            return false;
        }
        DeviceMdmEnrollment previous = machine.getMdmEnrollment();
        DeviceMdmEnrollment enrollment = MdmEnrollmentResolver.resolve(facts, previous);
        Integer protectionStatus = facts.getBitLockerProtectionStatus();
        Integer conversion = facts.getBitLockerConversionStatus();
        Boolean bitLockerOn = BitLockerFacts.bitLockerOn(protectionStatus);
        BitLockerConversionStatus conversionStatus = BitLockerFacts.conversionStatus(conversion);
        MachineUpdate update = machineUpdate()
                .set(MDM_ENROLLMENT, enrollment)
                .set(DISK_ENCRYPTION_BITLOCKER_ON, bitLockerOn)
                .set(DISK_ENCRYPTION_CONVERSION_STATUS, conversionStatus);
        Instant fleetUpdatedAt = facts.getFleetUpdatedAt();
        boolean recorded = updateIfNewer(tenantId, machineId, MDM_ENROLLMENT_FLEET_UPDATED_AT, fleetUpdatedAt, update);
        if (recorded) {
            log.info("MDM state of machineId={} tenantId={} is {}", machineId, tenantId, enrollment.getState());
        }
        return recorded;
    }

    public boolean recordDiskEncryption(String tenantId, String machineId, HostDiskEncryptionFacts facts) {
        boolean removed = facts.isRemoved();
        Instant keyStoredAt = removed ? null : facts.getKeyStoredAt();
        String clientError = facts.getClientError();
        String error = removed ? null : trimToNull(clientError);
        String keyProtectorId = facts.getKeyProtectorId();
        String keyId = removed ? null : trimToNull(keyProtectorId);
        boolean required = !removed && facts.isRequired();
        Instant fleetUpdatedAt = facts.getFleetUpdatedAt();
        MachineUpdate update = machineUpdate()
                .set(DISK_ENCRYPTION_REQUIRED, required)
                .set(DISK_ENCRYPTION_ERROR, error)
                .set(DISK_ENCRYPTION_RECOVERY_KEY_STORED, keyStoredAt != null)
                .set(DISK_ENCRYPTION_RECOVERY_KEY_STORED_AT, keyStoredAt)
                .set(DISK_ENCRYPTION_KEY_PROTECTOR_ID, keyId)
                .set(DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT, fleetUpdatedAt);
        boolean recorded = updateIfNewer(tenantId, machineId, DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT, fleetUpdatedAt,
                update);
        if (recorded) {
            log.info("Disk encryption of machineId={} tenantId={}: required={}, recoveryKeyStored={}", machineId,
                    tenantId, required, keyStoredAt != null);
        }
        return recorded;
    }

    private Machine findOfTenant(String tenantId, String machineId) {
        Query query = Query.query(Criteria.where(MACHINE_ID_FIELD).is(machineId).and(TENANT_ID_FIELD).is(tenantId));
        query.fields().include(MDM_ENROLLMENT_FIELD);
        return mongoTemplate.findOne(query, Machine.class);
    }

    // Fleet's row time orders the writes: a replayed or older row matches nothing
    private boolean updateIfNewer(String tenantId, String machineId, MachineField<Instant> fleetUpdatedAt, Instant at,
                                  MachineUpdate update) {
        String path = fleetUpdatedAt.path();
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        Criteria older = new Criteria().orOperator(Criteria.where(path).is(null), Criteria.where(path).lt(at));
        Criteria guard = new Criteria().andOperator(tenant, older);
        return machineWriter.update(machineId, guard, update).isPresent();
    }
}
