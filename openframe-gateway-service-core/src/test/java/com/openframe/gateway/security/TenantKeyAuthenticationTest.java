package com.openframe.gateway.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.JwtConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantKeyAuthenticationTest {

    private static final int KEY_SIZE = 2048;
    private static final String SHARED_ISSUER = "https://auth.example";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String TENANT_A_ISSUER = "https://auth.example/tenant-a";
    private static final String TENANT_B_ISSUER = "https://auth.example/tenant-b";
    private static final String KEY_ID_A = "key-a";
    private static final String SUBJECT = "agent_machine-1";
    private static final String AGENT_ROLE = "ROLE_AGENT";
    private static final GrantedAuthority AGENT_AUTHORITY = new SimpleGrantedAuthority(AGENT_ROLE);
    private static final String NOT_VALIDATED = "Failed to validate the token";
    private static final String HEADER_NAMING_KEY_A = "{\"alg\":\"RS256\",\"kid\":\"key-a\"}";
    private static final String NOT_CLAIMS = "not claims";
    private static final String ANY_SIGNATURE = "signature";
    private static final String PART_SEPARATOR = ".";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Instant TWO_HOURS_AGO = Instant.now().minusSeconds(7200);
    private static final Instant AN_HOUR_AGO = Instant.now().minusSeconds(3600);
    private static final Instant IN_FIVE_MINUTES = Instant.now().plusSeconds(300);
    private static final RSAKey KEY_A = newKey(KEY_ID_A);

    @Mock private JwtConfig jwtConfig;
    @Mock private AgentTokenKeys agentTokenKeys;

    private TenantKeyAuthentication tenantKeyAuthentication;

    @BeforeEach
    void setUp() {
        AgentTokenIssuers agentTokenIssuers = new AgentTokenIssuers(jwtConfig);
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> Flux.just(AGENT_AUTHORITY));
        tenantKeyAuthentication = new TenantKeyAuthentication(agentTokenIssuers, agentTokenKeys, converter);
    }

    @Test
    void authenticate_tokenOfATenantSignedWithThatTenantsKey_authenticatedWithTheAuthoritiesOfTheConverter()
            throws JOSEException {
        // setup
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));

        // execution
        Authentication authentication = tenantKeyAuthentication.authenticate(bearer).block(TIMEOUT);

        // verifications
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(SUBJECT);
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly(AGENT_ROLE);
    }

    @Test
    void authenticate_tokenNamesTenantBButIsSignedWithTheKeyOfTenantA_onlyTheKeysOfTenantBAskedAndRefused()
            throws JOSEException {
        // setup
        String token = token(TENANT_B_ISSUER, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_B, KEY_ID_A)).thenReturn(Flux.empty());
        Mono<Authentication> authentication = tenantKeyAuthentication.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage(NOT_VALIDATED);
        verify(agentTokenKeys, never()).of(TENANT_A, KEY_ID_A);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://auth.example",
            "https://auth.example/",
            "https://auth.example/tenant-a/more",
            "https://auth.example.other/tenant-a"
    })
    void authenticate_issuerOutsideTheTenantFamily_refusedWithoutAskingForAKey(String issuer) throws JOSEException {
        // setup
        String token = token(issuer, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        Mono<Authentication> authentication = tenantKeyAuthentication.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage(NOT_VALIDATED);
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_tokenWithoutAnIssuer_refusedWithoutAskingForAKey() throws JOSEException {
        // setup
        String token = token(null, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        Mono<Authentication> authentication = tenantKeyAuthentication.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage(NOT_VALIDATED);
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_claimsThatCannotBeRead_refusedWithoutAskingForAKey() {
        // setup
        String header = Base64URL.encode(HEADER_NAMING_KEY_A).toString();
        String payload = Base64URL.encode(NOT_CLAIMS).toString();
        String signature = Base64URL.encode(ANY_SIGNATURE).toString();
        String token = header + PART_SEPARATOR + payload + PART_SEPARATOR + signature;
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        Mono<Authentication> authentication = tenantKeyAuthentication.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage(NOT_VALIDATED);
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_expiredTokenOfATenant_refused() throws JOSEException {
        // setup
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, TWO_HOURS_AGO, AN_HOUR_AGO);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        Mono<Authentication> authentication = tenantKeyAuthentication.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessageContaining("Jwt expired at");
    }

    private static String token(String issuer, Instant issuedAt, Instant expiresAt) throws JOSEException {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(SUBJECT)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID_A).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(KEY_A));
        return jwt.serialize();
    }

    private static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(KEY_SIZE).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
