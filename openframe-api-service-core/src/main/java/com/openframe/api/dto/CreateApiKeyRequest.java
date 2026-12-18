package com.openframe.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Builder;

import java.time.Instant;

/**
 * Request DTO for creating a new API key.
 *
 * @param name        shown in the key list
 * @param description optional
 * @param expiresAt   required once roles are on: in the future and at most a year ahead
 * @param roleId      the key's own role; null follows its owner's role and customers, so it is never wider
 * @param customers   the key's customers with {@code roleId}; null is every customer
 */
@Builder
public record CreateApiKeyRequest(
        @NotBlank(message = "name must not be blank")
        String name,
        String description,
        Instant expiresAt,
        String roleId,
        ApiKeyCustomers customers
) {

    /** A key that follows its owner's access, as before roles. */
    public CreateApiKeyRequest(String name, String description, Instant expiresAt) {
        this(name, description, expiresAt, null, null);
    }
}
