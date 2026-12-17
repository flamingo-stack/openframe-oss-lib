package com.openframe.data.service.machine;

import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceType;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DirectorySource;
import com.openframe.data.document.device.EnrolledVia;
import com.openframe.data.document.device.DirectoryUserLink;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.device.chocolatey.ChocolateyDecision;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.OsType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.data.service.machine.MachineField.field;


public final class MachineFields {

    public static final MachineField<String> NICKNAME = field("nickname", Machine::setNickname);
    public static final MachineField<String> DISPLAY_NAME = field("displayName", Machine::setDisplayName);
    public static final MachineField<String> HOSTNAME = field("hostname", Machine::setHostname);
    public static final MachineField<Instant> FETCHED_LOG_KEY_CREATED_AT =
            field("fetchedLogKeyCreatedAt", Machine::setFetchedLogKeyCreatedAt);
    public static final MachineField<DeviceStatus> STATUS = field("status", Machine::setStatus);
    public static final MachineField<String> ENROLLMENT_ID = field("enrollmentId", Machine::setEnrollmentId);
    public static final MachineField<EnrolledVia> ENROLLED_VIA = field("enrolledVia", Machine::setEnrolledVia);
    public static final MachineField<TelemetryStatus> TELEMETRY_STATUS =
            field("telemetryStatus", Machine::setTelemetryStatus);
    public static final MachineField<Instant> FIRST_CONNECTED_AT = field("firstConnectedAt", Machine::setFirstConnectedAt);
    public static final MachineField<Instant> ORGANIZATION_ASSIGNED_AT = field("organizationAssignedAt", Machine::setOrganizationAssignedAt);
    public static final MachineField<DeviceType> TYPE = field("type", Machine::setType);
    public static final MachineField<Instant> LAST_SEEN = field("lastSeen", Machine::setLastSeen);
    public static final MachineField<String> ORGANIZATION_ID = field("organizationId", Machine::setOrganizationId);
    public static final MachineField<String> AGENT_VERSION = field("agentVersion", Machine::setAgentVersion);
    public static final MachineField<Long> AGENT_VERSION_KEY = field("agentVersionKey", Machine::setAgentVersionKey);
    public static final MachineField<OsType> OS_TYPE = field("osType", Machine::setOsType);
    public static final MachineField<String> OS_VERSION = field("osVersion", Machine::setOsVersion);
    public static final MachineField<String> OS_BUILD = field("osBuild", Machine::setOsBuild);
    public static final MachineField<Set<String>> WITHHELD_TOOL_AGENTS =
            field("withheldToolAgents", Machine::setWithheldToolAgents);
    public static final MachineField<String> USER_ID = field("userId", Machine::setUserId);
    public static final MachineField<String> TIMEZONE = field("timezone", Machine::setTimezone);
    public static final MachineField<Instant> STUCK_NOTIFIED_AT = field("stuckNotifiedAt", Machine::setStuckNotifiedAt);
    public static final MachineField<Instant> PENDING_SINCE = field("pendingSince", Machine::setPendingSince);
    public static final MachineField<Map<PackageManagerType, PackageManagerState>> PACKAGE_MANAGERS =
            field("packageManagers", Machine::setPackageManagers);
    public static final MachineField<MachineChocolatey> CHOCOLATEY = field("chocolatey", Machine::setChocolatey);
    public static final MachineField<ChocolateyDecision> CHOCOLATEY_DECISION =
            field("chocolateyDecision", Machine::setChocolateyDecision);
    public static final MachineField<Map<PackageManagerType, MachinePackageManagerDetails>> PACKAGE_MANAGER_DETAILS =
            field("packageManagerDetails", Machine::setPackageManagerDetails);

    // Hardware facts: copied from the registration request, then filled from the Fleet host where still blank
    public static final MachineField<String> SERIAL_NUMBER = field("serialNumber", Machine::setSerialNumber);
    public static final MachineField<String> MODEL = field("model", Machine::setModel);
    public static final MachineField<String> MANUFACTURER = field("manufacturer", Machine::setManufacturer);
    public static final MachineField<String> OS_UUID = field("osUuid", Machine::setOsUuid);
    public static final MachineField<String> COMPUTER_NAME = field("computerName", Machine::setComputerName);
    // The facts the Fleet host facts backfill looks for: a machine missing any of them is due a Fleet read
    public static final List<MachineField<String>> FLEET_HOST_FACTS =
            List.of(SERIAL_NUMBER, MODEL, MANUFACTURER, OS_UUID, COMPUTER_NAME);

    // Directory summary: written only by an external directory integration
    public static final MachineField<List<DirectorySource>> DIRECTORY_SOURCES =
            field("directorySources", Machine::setDirectorySources);
    public static final MachineField<DirectoryUserLink> DIRECTORY_USER_LINK =
            field("directoryUserLink", Machine::setDirectoryUserLink);
    public static final MachineField<List<String>> DIRECTORY_USER_IDS =
            field("directoryUserIds", Machine::setDirectoryUserIds);
    public static final MachineField<String> DIRECTORY_USER_NAME =
            field("directoryUserName", Machine::setDirectoryUserName);

    // Windows lock: the nested fields are written only while the machine holds a lock
    public static final MachineField<DeviceLock> LOCK = field("lock", Machine::setLock);
    public static final MachineField<String> LOCK_REQUEST_ID =
            field("lock.requestId", (machine, requestId) -> machine.getLock().setRequestId(requestId));
    public static final MachineField<DeviceLockState> LOCK_STATE =
            field("lock.state", (machine, state) -> machine.getLock().setState(state));
    public static final MachineField<Instant> LOCK_REQUESTED_AT =
            field("lock.requestedAt", (machine, requestedAt) -> machine.getLock().setRequestedAt(requestedAt));
    public static final MachineField<Instant> LOCK_LOCKED_AT =
            field("lock.lockedAt", (machine, lockedAt) -> machine.getLock().setLockedAt(lockedAt));
    public static final MachineField<Instant> LOCK_FAILED_AT =
            field("lock.failedAt", (machine, failedAt) -> machine.getLock().setFailedAt(failedAt));
    public static final MachineField<String> LOCK_ERROR =
            field("lock.error", (machine, error) -> machine.getLock().setError(error));

    // Windows wipe: the nested fields are written only while the machine holds a wipe
    public static final MachineField<DeviceWipe> WIPE = field("wipe", Machine::setWipe);
    public static final MachineField<String> WIPE_REQUEST_ID =
            field("wipe.requestId", (machine, requestId) -> machine.getWipe().setRequestId(requestId));
    public static final MachineField<DeviceWipeState> WIPE_STATE =
            field("wipe.state", (machine, state) -> machine.getWipe().setState(state));
    public static final MachineField<Instant> WIPE_REQUESTED_AT =
            field("wipe.requestedAt", (machine, requestedAt) -> machine.getWipe().setRequestedAt(requestedAt));
    public static final MachineField<Instant> WIPE_WIPED_AT =
            field("wipe.wipedAt", (machine, wipedAt) -> machine.getWipe().setWipedAt(wipedAt));
    public static final MachineField<Instant> WIPE_FAILED_AT =
            field("wipe.failedAt", (machine, failedAt) -> machine.getWipe().setFailedAt(failedAt));
    public static final MachineField<String> WIPE_ERROR =
            field("wipe.error", (machine, error) -> machine.getWipe().setError(error));

    public static final MachineField<DeviceMdmEnrollment> MDM_ENROLLMENT =
            field("mdmEnrollment", Machine::setMdmEnrollment);
    public static final MachineField<Instant> MDM_ENROLLMENT_FLEET_UPDATED_AT = field("mdmEnrollment.fleetUpdatedAt",
            (machine, updatedAt) -> machine.getMdmEnrollment().setFleetUpdatedAt(updatedAt));
    public static final MachineField<Boolean> DISK_ENCRYPTION_BITLOCKER_ON = field("diskEncryption.bitLockerOn",
            (machine, on) -> diskEncryptionOf(machine).setBitLockerOn(on));
    public static final MachineField<BitLockerConversionStatus> DISK_ENCRYPTION_CONVERSION_STATUS =
            field("diskEncryption.conversionStatus",
                    (machine, status) -> diskEncryptionOf(machine).setConversionStatus(status));
    public static final MachineField<Boolean> DISK_ENCRYPTION_REQUIRED = field("diskEncryption.required",
            (machine, required) -> diskEncryptionOf(machine).setRequired(required));
    public static final MachineField<String> DISK_ENCRYPTION_ERROR = field("diskEncryption.error",
            (machine, error) -> diskEncryptionOf(machine).setError(error));
    public static final MachineField<Boolean> DISK_ENCRYPTION_RECOVERY_KEY_STORED =
            field("diskEncryption.recoveryKeyStored",
                    (machine, stored) -> diskEncryptionOf(machine).setRecoveryKeyStored(stored));
    public static final MachineField<Instant> DISK_ENCRYPTION_RECOVERY_KEY_STORED_AT =
            field("diskEncryption.recoveryKeyStoredAt",
                    (machine, storedAt) -> diskEncryptionOf(machine).setRecoveryKeyStoredAt(storedAt));
    public static final MachineField<String> DISK_ENCRYPTION_KEY_PROTECTOR_ID = field("diskEncryption.keyProtectorId",
            (machine, id) -> diskEncryptionOf(machine).setKeyProtectorId(id));
    public static final MachineField<Instant> DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT =
            field("diskEncryption.requirementUpdatedAt",
                    (machine, updatedAt) -> diskEncryptionOf(machine).setRequirementUpdatedAt(updatedAt));
    public static final MachineField<Instant> RECOVERY_KEY_LAST_VIEWED_AT = field(
            "diskEncryption.recoveryKeyLastViewedAt",
            (machine, viewedAt) -> diskEncryptionOf(machine).setRecoveryKeyLastViewedAt(viewedAt));
    public static final MachineField<String> RECOVERY_KEY_LAST_VIEWED_BY = field(
            "diskEncryption.recoveryKeyLastViewedBy",
            (machine, viewedBy) -> diskEncryptionOf(machine).setRecoveryKeyLastViewedBy(viewedBy));

    public static final MachineField<Instant> UPDATED_AT = field("updatedAt", Machine::setUpdatedAt);

    private MachineFields() {
    }

    private static DeviceDiskEncryption diskEncryptionOf(Machine machine) {
        if (machine.getDiskEncryption() == null) {
            machine.setDiskEncryption(new DeviceDiskEncryption());
        }
        return machine.getDiskEncryption();
    }
}
