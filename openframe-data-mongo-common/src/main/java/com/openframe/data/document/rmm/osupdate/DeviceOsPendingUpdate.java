package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "device_os_pending_updates")
@CompoundIndex(
        name = "tenant_machine_identifier",
        def = "{'tenantId': 1, 'machineId': 1, 'identifier': 1}",
        unique = true)
@CompoundIndex(
        name = "tenant_identifier_discovered",
        def = "{'tenantId': 1, 'identifier': 1, 'discoveredAt': -1, 'machineId': -1}")
public class DeviceOsPendingUpdate implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    private String machineId;

    // The customer of the device, copied at the report: a device keeps its customer for life.
    private String organizationId;

    private OsPlatform platform;

    private String identifier;

    // Starts the deadline of this device and update. Set by the first report that names the update, never moved.
    private Instant discoveredAt;
    // Null = the device's latest install of the update did not fail, or it never tried.
    private Instant lastInstallFailedAt;

    private Boolean downloaded;
    // True = the device says the update is installed and waits for a restart. Null on macOS.
    private Boolean rebootRequired;

    private MacosUpdatePresence macosPresence;
}
