package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.annotation.Version;
import org.springframework.data.domain.Persistable;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

// One row per update on one device, with its status there now.
// WARNING: derived at every report of the device from DeviceOsPendingUpdate (what waits on it) and
// DeviceOsUpdateHistoryEntry (its install attempts): never the source of either. Read from both sides: the
// devices of an update and the updates of a device.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "os_update_devices")
@CompoundIndex(
        name = "tenant_machine_identifier",
        def = "{'tenantId': 1, 'machineId': 1, 'identifier': 1}",
        unique = true)
@CompoundIndex(
        name = "tenant_platform_identifier_pending",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'pendingSince': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_platform_identifier_installed",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'installedAt': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_platform_identifier_stability",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'stabilityScore': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_platform_identifier_status",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'status': 1, 'organizationId': 1}")
@CompoundIndex(
        name = "tenant_organization_platform_identifier",
        def = "{'tenantId': 1, 'organizationId': 1, 'platform': 1, 'identifier': 1}")
@CompoundIndex(
        name = "tenant_platform_identifier_product",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'osProductName': 1, 'organizationId': 1}")
@CompoundIndex(
        name = "tenant_machine_status_at",
        def = "{'tenantId': 1, 'machineId': 1, 'statusAt': -1, '_id': -1}")
@CompoundIndex(
        name = "tenant_status_id",
        def = "{'tenantId': 1, 'status': 1, '_id': 1}")
public class OsUpdateOnDevice implements TenantScoped, Persistable<String> {

    @Id
    private String id;

    // WARNING: the device's report and the answers to an install command write the same row from different pods.
    @Version
    private Long version;

    private String tenantId;

    private String machineId;

    // WARNING: the customer of the device as of its last report: a device registered again under another customer
    // keeps the old one here until it reports.
    private String organizationId;

    private OsPlatform platform;

    // WARNING: the edition of the device as of its last report, e.g. "Windows 11 Pro". A row written before this
    // field has none until its device reports again.
    private String osProductName;

    private String identifier;

    // WARNING: OsUpdateStability.score of the device's latest install of the update, kept here only to sort the
    // devices of an update by it: set by each report from the ratings it made. Null = not rated.
    private Double stabilityScore;

    private OsUpdateOnDeviceStatus status;

    // WARNING: lastInstallFailedAt of a FAILED update, installedAt of the others, kept here only to sort the updates
    // of a device by it: set again with every change of status, installedAt or lastInstallFailedAt. A row written
    // before this field has none until it changes.
    private Instant statusAt;

    // Null = the device does not list the update as pending.
    private Instant pendingSince;

    // Null = no successful install of the update is known.
    // WARNING: the row is removed DeviceOsUpdateHistoryEntry.RETENTION after this moment (TTL index, MongoIndexConfig).
    private Instant installedAt;

    // Null = the update is not pending, or the device's latest install of it did not fail.
    private Instant lastInstallFailedAt;

    // Null with a failed install = the device gave no code. DEVICE_CLOCK_WRONG is the backend's: the device refused
    // the install for its clock, which Windows does not know of, so lastInstallFailedAt stays Windows' own.
    private String lastInstallErrorCode;

    // Failed installs of the update on the device since it last installed: the second one is told.
    // WARNING: a row stored before this field has 0, even a FAILED one.
    private int failedInstallCount;

    // requestId of the command the device is installing the update by. Null = status is not INSTALLING.
    private String installRequestId;

    // The moment we learned the device wrote that command down. Null = status is not INSTALLING.
    private Instant installingSince;

    // startBefore of the command the device is installing by: it is waited for until then and the answer timeout
    // after. Null = status is not INSTALLING, or that command had none.
    private Instant installStartBefore;

    private String restartPendingRequestId;

    // WARNING: a row stored before the version field has none: without this it would be inserted again.
    @Override
    @Transient
    public boolean isNew() {
        return id == null;
    }
}
