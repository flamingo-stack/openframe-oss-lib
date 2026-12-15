package com.openframe.data.document.agent;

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
@Document(collection = "agent_token_keys")
@CompoundIndex(
        name = "agent_token_keys_tenant_active_unique",
        def = "{'tenantId': 1, 'active': 1}",
        unique = true,
        partialFilter = "{ 'active': true }"
)
@CompoundIndex(
        name = "agent_token_keys_tenant_key_unique",
        def = "{'tenantId': 1, 'keyId': 1}",
        unique = true
)
public class AgentTokenKey implements TenantScoped {

    @Id
    private String id;
    private String tenantId;
    private String keyId;
    private String publicPem;
    private String privateEncrypted;
    private boolean active;
    private Instant createdAt;
}
