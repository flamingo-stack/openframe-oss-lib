package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "device_os_states")
@CompoundIndex(
        name = "tenant_machine",
        def = "{'tenantId': 1, 'machineId': 1}",
        unique = true)
@CompoundIndex(
        name = "tenant_organization",
        def = "{'tenantId': 1, 'organizationId': 1}")
@CompoundIndex(name = "tenant_policy_id", def = "{'tenantId': 1, 'osUpdatePolicyId': 1, '_id': 1}")
@CompoundIndex(name = "tenant_scan_id", def = "{'tenantId': 1, 'lastScanAt': 1, '_id': 1}")
public class DeviceOsState implements TenantScoped {

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    private String machineId;

    // WARNING: the customer of the device as of its last report: a device registered again under another customer
    // keeps the old one here until it reports.
    private String organizationId;

    private OsPlatform platform;

    private String osVersion;

    private String osBuild;

    private String osProductName;

    // Null = the agent of the device does not report it.
    private OsProductType osProductType;

    private OsUpdateScanState scanState;

    private Instant lastScanAt;

    // Anything but CONFIRMED: the stored pending updates are from an earlier report, not from this one.
    private OsUpdateListConfidence pendingUpdatesConfidence;

    private OsPatchState patchState;

    private OsRebootPending rebootPending;

    private Instant rebootPendingSince;

    // Null = the user is not asked to restart.
    private OsUpdateRestartPrompt restartPrompt;

    private OsUpdateManageability manageability;

    private OsUpdateAuthorization osUpdateAuthorization;

    private LastOsInstall lastOsInstall;

    // Null = an agent from before it could install OS updates: it cannot.
    private Boolean osUpdateInstall;

    // What the agent holds, not what the device has now: OsUpdatePolicyStateService compares them. Null = an agent
    // from before it knew the state.
    private Boolean autoUpdateByPolicy;

    // Windows Reliability Monitor's index, 1 to 10, from the latest report that has one. Null = never reported.
    private Double windowsStabilityIndex;

    // The policy that names the device. Null = none.
    private String osUpdatePolicyId;

    private Instant reportedAt;

    private Instant receivedAt;

    // WARNING: the one rule of which device can install OS updates; the install tick of the policies asks Mongo for
    // osUpdateInstall: true, the same rule.
    public boolean isOsUpdateInstallable() {
        return Boolean.TRUE.equals(osUpdateInstall);
    }
}
