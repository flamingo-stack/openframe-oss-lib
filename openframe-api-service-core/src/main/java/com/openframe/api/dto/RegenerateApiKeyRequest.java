package com.openframe.api.dto;

import java.time.Instant;

/**
 * Optional body of a key rotation.
 *
 * @param expiresAt when the new key ends; required for a key past its expiry, otherwise the new key keeps the old
 *                  key's expiry when it is null
 */
public record RegenerateApiKeyRequest(Instant expiresAt) {
}
