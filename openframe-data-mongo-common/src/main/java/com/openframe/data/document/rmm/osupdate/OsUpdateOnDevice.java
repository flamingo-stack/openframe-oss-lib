package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

// WARNING: derived from the device's pending updates and install history at every report, for the lists of an
// update's devices: never the source of either.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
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
        name = "tenant_platform_identifier_status",
        def = "{'tenantId': 1, 'platform': 1, 'identifier': 1, 'status': 1, 'organizationId': 1}")
@CompoundIndex(
        name = "tenant_organization_platform_identifier",
        def = "{'tenantId': 1, 'organizationId': 1, 'platform': 1, 'identifier': 1}")
public class OsUpdateOnDevice implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    private String machineId;

    // WARNING: the customer of the device as of its last report: a device registered again under another customer
    // keeps the old one here until it reports.
    private String organizationId;

    private OsPlatform platform;

    private String identifier;

    private OsUpdateOnDeviceStatus status;

    // Null = the device does not list the update as pending.
    private Instant pendingSince;

    // Null = no successful install of the update is known.
    // WARNING: the row is removed DeviceOsUpdateHistoryEntry.RETENTION after this moment (TTL index, MongoIndexConfig).
    private Instant installedAt;

    // Null = the update is not pending, or the device's latest install of it did not fail.
    private Instant lastInstallFailedAt;

    // Null with a failed install = the device gave no code.
    private String lastInstallErrorCode;
}
