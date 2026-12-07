package com.openframe.data.document.rmm.osupdate;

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
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "os_update_policies")
@CompoundIndex(name = "tenant_created", def = "{'tenantId': 1, 'createdAt': 1}")
public class OsUpdatePolicy implements TenantScoped {

    @Id
    private String id;

    @Version
    private Long version;

    private String tenantId;

    private String name;

    private boolean enabled;

    // Counted from the first time the user is asked to restart. Null = no deadline: the device restarts when
    // its user does.
    private Long restartDeadlineSeconds;

    // Null while there is no deadline.
    private Integer restartCountdownSeconds;

    // Null = updates install at any time.
    private OsUpdateInstallWindow installWindow;

    private int daysAfterRelease;

    // What happens when an update goes wrong on a device. Null = no incident and no ticket.
    private OsUpdateIncidentSettings incidentSettings;

    // The organizations whose devices join this policy by themselves. Null or empty = of every organization.
    private List<String> organizationIds;

    // The devices that join this policy by themselves. Null = no device joins it by itself.
    private OsProductType osProductType;

    private Instant createdAt;

    private Instant updatedAt;
}
