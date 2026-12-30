package com.openframe.data.document.mdm;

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

@CustomerScoped
@Document(collection = "lock_screen_messages")
@CompoundIndex(name = "tenant_organization_idx", def = "{'tenantId': 1, 'organizationId': 1}", unique = true)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LockScreenMessage implements TenantScoped {

    @Id
    private String id;

    private String tenantId;

    private String organizationId;

    private String message;

    private String updatedBy;

    private Instant updatedAt;

    @Version
    private Long version;
}
