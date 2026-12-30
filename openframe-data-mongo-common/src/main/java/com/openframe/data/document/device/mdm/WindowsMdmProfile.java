package com.openframe.data.document.device.mdm;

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
import java.util.List;

/** Stores a workspace's Windows profile, selected customers and incident rule. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped(field = "organizationIds", many = true)
@Document("windows_mdm_profiles")
@CompoundIndex(name = "windows_profiles_tenant_name_unique", def = "{'tenantId':1, 'nameKey':1}", unique = true)
public class WindowsMdmProfile implements TenantScoped {

    @Id
    private String id;
    private String tenantId;
    private String name;
    private String nameKey;
    private String payload;
    private List<String> organizationIds;
    private String createdBy;
    private Instant createdAt;
    private MdmProfileIncidentRule incidentRule;
    private Instant automaticTicketEnabledAt;
    private State state;
    private String leaseOwner;
    private Instant leaseUntil;
    private long assignmentGeneration;
    private PendingAssignment pendingAssignment;

    /** Records a customer and rule change while Fleet applies its device assignments. */
    public record PendingAssignment(List<String> organizationIds, MdmProfileIncidentRule incidentRule,
                                    Instant requestedAt) {
    }

    public enum State {
        CREATING,
        ACTIVE,
        DELETING
    }
}
