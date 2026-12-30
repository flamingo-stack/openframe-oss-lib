package com.openframe.api.dto;

import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;

/**
 * Response DTO for API key information (without the secret)
 */
@Data
@Builder
public class ApiKeyResponse {
    private String id;
    private String name;
    private String description;
    private boolean enabled;
    private Instant createdAt;
    private Instant updatedAt;
    /** User ID that created the key */
    private String createdBy;
    /** User ID that last modified the key */
    private String updatedBy;
    private Instant lastUsed;
    private Instant expiresAt;
    private Long totalRequests;
    private Long successfulRequests;
    private Long failedRequests;

    /** The key's own role; null when it follows its owner's. */
    private String roleId;

    /** The key's customers; null when it follows its owner's. */
    private ApiKeyCustomers customers;

    /**
     * Why the key does not work although nobody disabled it by hand: its owner's access was reduced, its owner
     * was removed, or it expired. Such a key is never enabled again; the owner creates a new one.
     */
    private ApiKeyDisabledReason disabledReason;
} 