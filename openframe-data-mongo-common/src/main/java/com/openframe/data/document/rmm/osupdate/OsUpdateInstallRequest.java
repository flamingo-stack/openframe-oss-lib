package com.openframe.data.document.rmm.osupdate;

import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.rmm.script.ExecutionSource;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

// One press of an install button, or one run of a policy: who asked to install what. The command of each device
// is an OsUpdateInstallRequestDevice.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_update_install_requests")
public class OsUpdateInstallRequest implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    // User.id of the technician. Null = not started by a person.
    private String initiatedBy;

    private ExecutionSource source;

    // Null = every device was asked.
    private String machineId;

    // OsUpdate.id. Null = every update was asked.
    private String osUpdateId;

    // Null or empty = the devices of every organization were asked.
    private List<String> organizationIds;

    // Only the updates whose last install failed were asked.
    private boolean failedOnly;

    // The devices a delivery route carried the command to.
    private int deviceCount;

    // WARNING: the request is removed 90 days after this moment.
    @Indexed(name = "os_update_install_requests_ttl", expireAfter = "90d")
    private Instant createdAt;
}
