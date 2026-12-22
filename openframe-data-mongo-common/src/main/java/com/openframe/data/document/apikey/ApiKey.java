package com.openframe.data.document.apikey;

import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.access.AccessAssignment;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "api_keys")
public class ApiKey implements TenantScoped {
    @Id
    private String keyId;
    @Indexed private String tenantId;

    private String hashedKey;
    private String name;
    private String description;

    @Indexed
    private String userId;

    /** Never used for access; replaced by {@link #access}. Kept so keys written before stay readable. */
    @Deprecated(since = "RBAC")
    private List<String> scopes;

    /**
     * Never used for access; replaced by {@link #access}. Kept because the gateway's audit still reads it, and
     * so keys written before stay readable.
     */
    @Deprecated(since = "RBAC")
    private List<String> roles;

    /**
     * The key's own role and customers from RBAC, never wider than its owner's; null keeps today's meaning: the
     * owner's access.
     */
    private AccessAssignment access;

    // Metadata
    private boolean enabled = true;

    /** Why the system disabled the key; null while it is enabled or when its owner disabled it. */
    private ApiKeyDisabledReason disabledReason;
    private Instant expiresAt;

    // Audit: timestamps are set explicitly by ApiKeyService (keyId is assigned before the first save,
    // so Spring Data auditing would not treat the document as new). createdBy/updatedBy hold the
    // id of the user who performed the write; automated maintenance (expiry) leaves updatedBy as the
    // last user who changed the key.
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;

    /**
     * Check if the API key is expired
     */
    public boolean isExpired() {
        return expiresAt != null && Instant.now().isAfter(expiresAt);
    }

    /**
     * Check if the API key is active (enabled and not expired)
     */
    public boolean isActive() {
        return enabled && !isExpired();
    }
}
