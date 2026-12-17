package com.openframe.data.document.sso;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SSOConfigTest {

    private static SSOConfig config(List<String> domains, SsoDomainVerification... verifications) {
        SSOConfig config = new SSOConfig();
        config.setAllowedDomains(domains);
        config.setDomainVerifications(verifications.length == 0 ? null : List.of(verifications));
        return config;
    }

    private static SsoDomainVerification pending(String domain) {
        return new SsoDomainVerification(domain, "token", null);
    }

    private static SsoDomainVerification verified(String domain) {
        return new SsoDomainVerification(domain, "token", Instant.now());
    }

    @Test
    void effectiveDomains_noDomains_empty() {
        assertThat(config(null).effectiveDomains(true)).isEmpty();
        assertThat(config(null).effectiveDomains(false)).isEmpty();
    }

    @Test
    void effectiveDomains_verificationNotRequired_everyDomainCounts() {
        SSOConfig config = config(List.of("acme.com", "new.com"), pending("new.com"));

        assertThat(config.effectiveDomains(false)).containsExactly("acme.com", "new.com");
    }

    @Test
    void effectiveDomains_verificationRequired_pendingDomainIsLeftOut() {
        SSOConfig config = config(List.of("old.com", "done.com", "new.com"), verified("done.com"), pending("new.com"));

        assertThat(config.effectiveDomains(true)).containsExactly("old.com", "done.com");
    }

    @Test
    void verificationOf_matchesTheDomainWhateverItsCase() {
        SSOConfig config = config(List.of("acme.com"), pending("acme.com"));

        assertThat(config.verificationOf("ACME.com")).isPresent();
        assertThat(config.verificationOf("other.com")).isEmpty();
        assertThat(config.verificationOf(null)).isEmpty();
        assertThat(config(List.of("acme.com")).verificationOf("acme.com")).isEmpty();
    }
}
