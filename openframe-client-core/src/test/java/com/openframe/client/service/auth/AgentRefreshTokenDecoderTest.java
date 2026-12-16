package com.openframe.client.service.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtService;
import com.openframe.security.jwt.SharedKeyUse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentRefreshTokenDecoderTest {

    private static final int KEY_SIZE = 2048;
    private static final String KEY_ID = "key-1";
    private static final String CLIENT_ID = "agent_machine-1";
    private static final String REFRESH_COUNT_CLAIM = "refresh_count";
    private static final long REFRESH_COUNT = 3L;
    private static final Instant IN_AN_HOUR = Instant.now().plusSeconds(3600);
    private static final Instant AN_HOUR_AGO = Instant.now().minusSeconds(3600);
    private static final RSAKey KEY = newKey();
    private static final RSAKey OTHER_KEY = newKey();

    @Mock private AgentTokenKeyService keyService;
    @Mock private JwtService jwtService;
    @Spy private AgentTokenProperties properties = new AgentTokenProperties();
    @InjectMocks private AgentRefreshTokenDecoder decoder;

    @ParameterizedTest
    @EnumSource(SharedKeyUse.class)
    void decode_tokenNamesAKeyOfThisTenant_checkedWithThatKey(SharedKeyUse sharedKey) throws JOSEException {
        // setup
        properties.setSharedKey(sharedKey);
        String token = token(KEY, KEY_ID, IN_AN_HOUR);
        when(keyService.verificationKey(KEY_ID)).thenReturn(KEY.toRSAPublicKey());

        // execution
        Jwt jwt = decoder.decode(token);

        // verifications
        assertThat(jwt.getSubject()).isEqualTo(CLIENT_ID);
        assertThat(jwt.<Long>getClaim(REFRESH_COUNT_CLAIM)).isEqualTo(REFRESH_COUNT);
        verifyNoInteractions(jwtService);
    }

    @Test
    void decode_tokenNamesAKeyButIsSignedWithAnother_refused() throws JOSEException {
        // setup
        String token = token(OTHER_KEY, KEY_ID, IN_AN_HOUR);
        when(keyService.verificationKey(KEY_ID)).thenReturn(KEY.toRSAPublicKey());

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token));

        // verifications
        assertThat(refusal).hasMessageContaining("Invalid signature");
        verifyNoInteractions(jwtService);
    }

    @Test
    void decode_tokenNamesAKeyThisTenantDoesNotHave_sameRefusalRethrown() throws JOSEException {
        // setup
        String token = token(KEY, KEY_ID, IN_AN_HOUR);
        BadJwtException unknownKey = new BadJwtException("Unknown signing key");
        when(keyService.verificationKey(KEY_ID)).thenThrow(unknownKey);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token));

        // verifications
        assertThat(refusal).isSameAs(unknownKey);
        verifyNoInteractions(jwtService);
    }

    @Test
    void decode_expiredTokenThatNamesAKey_refusedAsExpired() throws JOSEException {
        // setup
        String token = token(KEY, KEY_ID, AN_HOUR_AGO);
        when(keyService.verificationKey(KEY_ID)).thenReturn(KEY.toRSAPublicKey());

        // execution
        JwtValidationException refusal = assertThrows(JwtValidationException.class, () -> decoder.decode(token));

        // verifications
        assertThat(refusal).hasMessageContaining("expired");
    }

    @ParameterizedTest
    @EnumSource(value = SharedKeyUse.class, names = {"SIGN", "ACCEPT"})
    void decode_tokenNamesNoKeyAndSharedKeyAccepted_checkedWithTheSharedKey(SharedKeyUse sharedKey) throws JOSEException {
        // setup
        properties.setSharedKey(sharedKey);
        String token = token(KEY, null, IN_AN_HOUR);
        Jwt checkedWithTheSharedKey = Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(CLIENT_ID)
                .build();
        when(jwtService.decodeToken(token)).thenReturn(checkedWithTheSharedKey);

        // execution
        Jwt jwt = decoder.decode(token);

        // verifications
        assertThat(jwt).isSameAs(checkedWithTheSharedKey);
        verifyNoInteractions(keyService);
    }

    @Test
    void decode_tokenNamesNoKeyAndSharedKeyRefused_refused() throws JOSEException {
        // setup
        properties.setSharedKey(SharedKeyUse.REFUSE);
        String token = token(KEY, null, IN_AN_HOUR);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token));

        // verifications
        assertThat(refusal).hasMessage("Tokens signed with the shared key are no longer accepted");
        verifyNoInteractions(jwtService, keyService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "garbage", "a.b.c"})
    void decode_unreadableTokenAndSharedKeyAccepted_refusalOfTheSharedKeyCheckRethrown(String unreadable) {
        // setup
        BadJwtException malformed = new BadJwtException("Malformed token");
        when(jwtService.decodeToken(unreadable)).thenThrow(malformed);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(unreadable));

        // verifications
        assertThat(refusal).isSameAs(malformed);
        verifyNoInteractions(keyService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "garbage", "a.b.c"})
    void decode_unreadableTokenAndSharedKeyRefused_refused(String unreadable) {
        // setup
        properties.setSharedKey(SharedKeyUse.REFUSE);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(unreadable));

        // verifications
        assertThat(refusal).hasMessage("Tokens signed with the shared key are no longer accepted");
        verifyNoInteractions(jwtService, keyService);
    }

    private static String token(RSAKey signingKey, String keyId, Instant expiresAt) throws JOSEException {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(CLIENT_ID)
                .claim(REFRESH_COUNT_CLAIM, REFRESH_COUNT)
                .issueTime(Date.from(AN_HOUR_AGO.minusSeconds(60)))
                .expirationTime(Date.from(expiresAt))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(KEY_SIZE).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
