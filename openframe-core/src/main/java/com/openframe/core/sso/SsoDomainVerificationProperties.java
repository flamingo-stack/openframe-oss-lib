package com.openframe.core.sso;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Proof of control for the email domains a tenant lists in its own SSO configuration. Read by the API,
 * which hands out and checks the DNS record, and by the authorization server, which decides which domains
 * count at sign-in.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openframe.sso.domain-verification")
public class SsoDomainVerificationProperties {

    /**
     * Off by default: every listed domain counts, as before. On: a domain added from then on counts only
     * after its DNS record was found.
     */
    private boolean enabled = false;

    /** Label put in front of the domain to build the name of the TXT record. */
    private String recordPrefix = "_openframe-verify";

    /** How long one DNS query may take. */
    private int lookupTimeoutMs = 3000;
}
