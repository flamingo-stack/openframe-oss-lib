package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

// The install command of one device in one press of an install button or one run of a policy's auto-update.
// WARNING: status is how far the command got, not how the installs ended: the outcome of each update is on its
// OsUpdateOnDevice.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_update_install_request_devices")
@CompoundIndex(
        name = "tenant_request_machine",
        def = "{'tenantId': 1, 'requestId': 1, 'machineId': 1}",
        unique = true)
@CompoundIndex(
        name = "tenant_status_machine_created",
        def = "{'tenantId': 1, 'status': 1, 'machineId': 1, 'createdAt': 1}")
@CompoundIndex(
        name = "tenant_status_id",
        def = "{'tenantId': 1, 'status': 1, '_id': 1}")
public class OsUpdateInstallRequestDevice implements TenantScoped {

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    // The id the commands of one press share.
    private String requestId;

    private String machineId;

    // OsUpdate.identifier of every update the command names.
    private List<String> identifiers;

    private OsUpdateInstallRequestDeviceStatus status;

    // WARNING: the command is removed 90 days after this moment.
    @Indexed(name = "os_update_install_request_devices_ttl", expireAfter = "90d")
    private Instant createdAt;

    // The last moment the device may start installing: the end of its install window less a margin. Null = install
    // now, a technician's install.
    private Instant startBefore;

    // User.id of the technician who asked for the install. Null = the policy's auto-update.
    private String requestedBy;

    private String parentEventId;
    private String rootEventId;
}
