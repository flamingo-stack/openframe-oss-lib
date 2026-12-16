package com.openframe.data.document.sso;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Proof-of-control state of one domain listed in {@link SSOConfig#getAllowedDomains()}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoDomainVerification {

    private String domain;

    /**
     * Random value, made for this tenant and domain, that the tenant publishes in a DNS TXT record.
     */
    private String token;

    /** When the record was found; null while the domain is pending. */
    private Instant verifiedAt;
}
