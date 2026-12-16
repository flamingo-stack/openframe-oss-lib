package com.openframe.authz.keys.signing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtEncodingException;

import java.net.URL;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.springframework.util.StringUtils.hasText;

/**
 * Signs the request tenant's tokens with its current signing key (Cloud KMS or local), RS256 only. A signing failure
 * fails the token: there is no fallback key.
 */
public class TenantJwtEncoder implements JwtEncoder {

    private final TenantSigningKeys keys;
    private final Supplier<String> tenantId;

    public TenantJwtEncoder(TenantSigningKeys keys, Supplier<String> tenantId) {
        this.keys = keys;
        this.tenantId = tenantId;
    }

    @Override
    public Jwt encode(JwtEncoderParameters parameters) throws JwtEncodingException {
        String tenant = tenantId.get();
        if (!hasText(tenant)) {
            throw new JwtEncodingException("Tenant id not resolved for token signing");
        }
        JwsHeader requested = parameters.getJwsHeader();
        if (requested != null && requested.getAlgorithm() != SignatureAlgorithm.RS256) {
            throw new JwtEncodingException("Only RS256 tokens are signed, requested " + requested.getAlgorithm());
        }
        JwtClaimsSet claims = parameters.getClaims();
        try {
            SigningKey key = keys.signingKey(tenant);
            JWSHeader header = header(requested, key.kid());
            SignedJWT jwt = new SignedJWT(header, nimbusClaims(claims));
            jwt.sign(new KeySigner(key));
            return Jwt.withTokenValue(jwt.serialize())
                    .headers(headers -> copyHeader(header, headers))
                    .claims(c -> c.putAll(claims.getClaims()))
                    .build();
        } catch (JOSEException | RuntimeException e) {
            throw new JwtEncodingException("Token signing failed for tenant " + tenant + ": " + e.getMessage(), e);
        }
    }

    private static void copyHeader(JWSHeader header, Map<String, Object> headers) {
        headers.putAll(header.toJSONObject());
        headers.put("alg", SignatureAlgorithm.RS256);
    }

    private static JWSHeader header(JwsHeader requested, String kid) {
        JWSHeader.Builder builder = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid);
        if (requested != null && requested.getType() != null) {
            builder.type(new JOSEObjectType(requested.getType()));
        }
        return builder.build();
    }

    // Nimbus writes Date claims as epoch seconds and needs strings for URLs
    private static JWTClaimsSet nimbusClaims(JwtClaimsSet claims) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder();
        for (Map.Entry<String, Object> claim : claims.getClaims().entrySet()) {
            builder.claim(claim.getKey(), nimbusValue(claim.getValue()));
        }
        return builder.build();
    }

    private static Object nimbusValue(Object value) {
        return switch (value) {
            case Instant instant -> Date.from(instant);
            case URL url -> url.toExternalForm();
            default -> value;
        };
    }

    private record KeySigner(SigningKey key) implements JWSSigner {

        @Override
        public Base64URL sign(JWSHeader header, byte[] signingInput) {
            return Base64URL.encode(key.sign(signingInput));
        }

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            return Set.of(JWSAlgorithm.RS256);
        }

        @Override
        public JCAContext getJCAContext() {
            return new JCAContext();
        }
    }
}
