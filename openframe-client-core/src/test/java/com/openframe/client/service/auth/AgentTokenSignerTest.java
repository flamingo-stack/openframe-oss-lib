package com.openframe.client.service.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import com.openframe.security.jwt.SharedKeyUse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;

import java.text.ParseException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentTokenSignerTest {

    private static final int KEY_SIZE = 2048;
    private static final String TENANT_ID = "tenant-a";
    private static final String TENANT_ISSUER = "https://auth.example/tenant-a";
    private static final String SHARED_KEY_ISSUER = "https://auth.openframe.com";
    private static final String KEY_ID = "key-1";
    private static final String SUBJECT = "agent_machine-1";
    private static final String MACHINE_ID_CLAIM = "machine_id";
    private static final String MACHINE_ID = "machine-1";
    private static final String SHARED_KEY_TOKEN = "signed-with-the-shared-key";
    private static final RSAKey KEY = newKey();

    @Mock private AgentTokenIssuers issuers;
    @Mock private AgentTokenKeyService keyService;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private JwtService jwtService;
    @Spy private AgentTokenProperties properties = new AgentTokenProperties();
    @InjectMocks private AgentTokenSigner signer;

    @Test
    void issuer_nothingConfigured_issuerOfTheSharedKey() {
        // setup

        // execution
        String issuer = signer.issuer();

        // verifications
        assertThat(issuer).isEqualTo(SHARED_KEY_ISSUER);
        verifyNoInteractions(issuers, tenantIdProvider, keyService);
    }

    @ParameterizedTest
    @EnumSource(value = SharedKeyUse.class, names = {"ACCEPT", "REFUSE"})
    void issuer_sharedKeyNoLongerSigns_issuerOfThisTenant(SharedKeyUse sharedKey) {
        // setup
        properties.setSharedKey(sharedKey);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(issuers.ofTenant(TENANT_ID)).thenReturn(TENANT_ISSUER);

        // execution
        String issuer = signer.issuer();

        // verifications
        assertThat(issuer).isEqualTo(TENANT_ISSUER);
    }

    @Test
    void sign_nothingConfigured_signedWithTheSharedKey() {
        // setup
        JwtClaimsSet claims = claims();
        when(jwtService.generateToken(claims)).thenReturn(SHARED_KEY_TOKEN);

        // execution
        String token = signer.sign(claims);

        // verifications
        assertThat(token).isEqualTo(SHARED_KEY_TOKEN);
        verifyNoInteractions(keyService);
    }

    @ParameterizedTest
    @EnumSource(value = SharedKeyUse.class, names = {"ACCEPT", "REFUSE"})
    void sign_sharedKeyNoLongerSigns_signedWithTheTenantKeyAndNamesIt(SharedKeyUse sharedKey)
            throws ParseException, JOSEException {
        // setup
        properties.setSharedKey(sharedKey);
        JwtClaimsSet claims = claims();
        RSASSAVerifier tenantKeyVerifier = new RSASSAVerifier(KEY.toRSAPublicKey());
        when(keyService.signingKey()).thenReturn(KEY);

        // execution
        String token = signer.sign(claims);

        // verifications
        SignedJWT signed = SignedJWT.parse(token);
        assertThat(signed.getHeader().getKeyID()).isEqualTo(KEY_ID);
        assertThat(signed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
        assertThat(signed.verify(tenantKeyVerifier)).isTrue();
        assertThat(signed.getJWTClaimsSet().getSubject()).isEqualTo(SUBJECT);
        assertThat(signed.getJWTClaimsSet().getIssuer()).isEqualTo(TENANT_ISSUER);
        assertThat(signed.getJWTClaimsSet().getStringClaim(MACHINE_ID_CLAIM)).isEqualTo(MACHINE_ID);
        verifyNoInteractions(jwtService);
    }

    private static JwtClaimsSet claims() {
        Instant now = Instant.now();
        return JwtClaimsSet.builder()
                .issuer(TENANT_ISSUER)
                .subject(SUBJECT)
                .claim(MACHINE_ID_CLAIM, MACHINE_ID)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(KEY_SIZE).keyID(KEY_ID).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
