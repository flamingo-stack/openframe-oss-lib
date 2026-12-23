package com.openframe.data.document.installer;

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
@Document(collection = "install_codes")
@CompoundIndex(name = "tenant_codeHash_idx", def = "{'tenantId':1,'codeHash':1}", unique = true)
@CompoundIndex(name = "tenant_linkTokenHash_idx", def = "{'tenantId':1,'linkTokenHash':1}", unique = true,
        partialFilter = "{'linkTokenHash': {'$exists': true}}")
public class InstallCode implements TenantScoped {

    @Id
    private String id;
    private String tenantId;
    private String codeHash;
    private String linkTokenHash;
    private String organizationId;
    private String createdBy;
    private String platform;
    private String mspName;
    private Instant createdAt;
    private Instant revokedAt;
    private Instant lastUsedAt;
    private long enrolledCount;
}
