package com.openframe.data.document.tenant;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

// The OAuth client a tenant's own services get internal-api service tokens with from the auth-server. Its secret is
// encrypted under the tenant's key, so only that tenant's workloads can read it.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "tenant_service_clients")
public class TenantServiceClient implements TenantScoped {
    @Id
    private String id;
    @Indexed(unique = true, name = "tenant_service_clients_tenant_unique")
    private String tenantId;
    private String clientId;
    private String secretEncrypted;
    @CreatedDate
    private Instant createdAt;
}
