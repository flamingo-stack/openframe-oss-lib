package com.openframe.security.jwt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentTokenIssuersTest {

    private static final String SHARED_ISSUER = "https://auth.example";
    private static final String TENANT_ID = "3f2b8c1e-5a4d-4e6f-9b7a-1c2d3e4f5a6b";
    private static final String TENANT_ISSUER = "https://auth.example/3f2b8c1e-5a4d-4e6f-9b7a-1c2d3e4f5a6b";
    private static final String SELF_HOSTED_TENANT_ISSUER = "https://auth.example/oss";
    private static final String TOO_LONG = "a".repeat(65);

    private JwtConfig jwtConfig;
    private AgentTokenIssuers issuers;

    @BeforeEach
    void setUp() {
        jwtConfig = new JwtConfig();
        jwtConfig.setIssuer(SHARED_ISSUER);
        issuers = new AgentTokenIssuers(jwtConfig);
    }

    @Test
    void ofTenant_tenantId_sharedIssuerWithTheTenantAsItsLastSegment() {
        // setup

        // execution
        String issuer = issuers.ofTenant(TENANT_ID);

        // verifications
        assertThat(issuer).isEqualTo(TENANT_ISSUER);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "a/b", "a b", "..", "a?b", "a#b", "a%2Fb"})
    void ofTenant_notATenantId_refused(String tenantId) {
        // setup

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> issuers.ofTenant(tenantId));

        // verifications
        assertThat(refusal).hasMessage("Not a tenant id: " + tenantId);
    }

    @Test
    void ofTenant_tenantIdLongerThan64Characters_refused() {
        // setup

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> issuers.ofTenant(TOO_LONG));

        // verifications
        assertThat(refusal).hasMessage("Not a tenant id: " + TOO_LONG);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void ofTenant_sharedIssuerNotConfigured_refused(String configured) {
        // setup
        jwtConfig.setIssuer(configured);

        // execution
        IllegalStateException refusal = assertThrows(IllegalStateException.class, () -> issuers.ofTenant(TENANT_ID));

        // verifications
        assertThat(refusal).hasMessage("The agent token issuer is not configured");
    }

    @ParameterizedTest
    @ValueSource(strings = {TENANT_ISSUER, SELF_HOSTED_TENANT_ISSUER})
    void isOfTenant_sharedIssuerFollowedByATenantId_true(String issuer) {
        // setup

        // execution
        boolean ofTenant = issuers.isOfTenant(issuer);

        // verifications
        assertThat(ofTenant).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "https://auth.example",
            "https://auth.example/",
            "https://auth.example//tenant-a",
            "https://auth.example/tenant-a/",
            "https://auth.example/tenant-a/more",
            "https://auth.example/tenant a",
            "https://auth.example/tenant-a?x=1",
            "https://auth.examplex/tenant-a",
            "https://auth.example.other/tenant-a",
            "https://other.example/tenant-a",
            "http://auth.example/tenant-a"
    })
    void isOfTenant_anyOtherIssuer_false(String issuer) {
        // setup

        // execution
        boolean ofTenant = issuers.isOfTenant(issuer);

        // verifications
        assertThat(ofTenant).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void isOfTenant_sharedIssuerNotConfigured_false(String configured) {
        // setup
        jwtConfig.setIssuer(configured);

        // execution
        boolean ofTenant = issuers.isOfTenant("/tenant-a");

        // verifications
        assertThat(ofTenant).isFalse();
    }

    @Test
    void tenantIdOf_issuerOfATenant_thatTenantId() {
        // setup

        // execution
        String tenantId = issuers.tenantIdOf(TENANT_ISSUER);

        // verifications
        assertThat(tenantId).isEqualTo(TENANT_ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"https://auth.example", "https://other.example/tenant-a", "https://auth.example/tenant-a/more"})
    void tenantIdOf_anyOtherIssuer_refused(String issuer) {
        // setup

        // execution
        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> issuers.tenantIdOf(issuer));

        // verifications
        assertThat(refusal).hasMessage("Not an agent token issuer of a tenant: " + issuer);
    }
}
