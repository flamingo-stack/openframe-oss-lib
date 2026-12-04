package com.openframe.authz.keys.signing;

import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Criteria 1 and 10 of CU-86afmtvhg: tokens are signed by the tenant's signing key, never by a local fallback. */
class TenantJwtEncoderTest {

    private static final String KEY = "projects/p/locations/l/keyRings/signing/cryptoKeys/acme";

    private final FakeKmsSigningClient kms = new FakeKmsSigningClient();
    private final String version = kms.createVersion(KEY);
    private final TenantSigningKeys keys = mock(TenantSigningKeys.class);

    private final SigningKey kmsKey = new SigningKey() {
        @Override
        public String kid() {
            return "thumb-1";
        }

        @Override
        public byte[] sign(byte[] signingInput) {
            return kms.sign(version, sha256(signingInput));
        }
    };

    @Test
    void signsRs256WithTheKidOfTheTenantsKeyAndAVerifiableSignature() throws Exception {
        when(keys.signingKey("acme")).thenReturn(kmsKey);
        TenantJwtEncoder encoder = new TenantJwtEncoder(keys, () -> "acme");

        Jwt jwt = encoder.encode(parameters());

        SignedJWT parsed = SignedJWT.parse(jwt.getTokenValue());
        assertThat(parsed.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(parsed.getHeader().getKeyID()).isEqualTo("thumb-1");
        assertThat(jwt.getHeaders()).containsEntry("kid", "thumb-1");
        assertThat(kms.signedWith).containsExactly(version);
        Jwt decoded = NimbusJwtDecoder.withPublicKey(kms.publicKey(version)).build().decode(jwt.getTokenValue());
        assertThat(decoded.getSubject()).isEqualTo("user-1");
        assertThat(decoded.getAudience()).containsExactly("openframe");
        assertThat(decoded.getClaimAsString("tenant_id")).isEqualTo("acme");
    }

    @Test
    void aKmsErrorFailsTheTokenWithoutAnyFallback() {
        when(keys.signingKey("acme")).thenReturn(kmsKey);
        kms.failSign = true;
        TenantJwtEncoder encoder = new TenantJwtEncoder(keys, () -> "acme");

        assertThatThrownBy(() -> encoder.encode(parameters())).isInstanceOf(JwtEncodingException.class);
        verify(keys).signingKey("acme");
    }

    @Test
    void aRequestWithoutTenantIsRefused() {
        TenantJwtEncoder encoder = new TenantJwtEncoder(keys, () -> " ");

        assertThatThrownBy(() -> encoder.encode(parameters())).isInstanceOf(JwtEncodingException.class);
        verify(keys, never()).signingKey(" ");
    }

    @Test
    void onlyRs256IsSigned() {
        when(keys.signingKey("acme")).thenReturn(kmsKey);
        TenantJwtEncoder encoder = new TenantJwtEncoder(keys, () -> "acme");
        JwtEncoderParameters es256 = JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.ES256).build(), claims());

        assertThatThrownBy(() -> encoder.encode(es256)).isInstanceOf(JwtEncodingException.class);
    }

    private static JwtEncoderParameters parameters() {
        return JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims());
    }

    private static JwtClaimsSet claims() {
        Instant now = Instant.now();
        return JwtClaimsSet.builder()
                .subject("user-1")
                .audience(List.of("openframe"))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .claim("tenant_id", "acme")
                .build();
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
