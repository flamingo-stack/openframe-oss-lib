package com.openframe.client.service.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenGeneratorTest {

    private static final int EXPIRATION_SECONDS = 604800;
    private static final int MAX_REFRESH_COUNT = 10;
    private static final String CLIENT_ID = "agent_machine-1";
    private static final String REFRESH_COUNT_CLAIM = "refresh_count";
    private static final String ISSUER_CLAIM = "iss";
    private static final long REFRESH_COUNT = 3L;
    private static final long NEXT_REFRESH_COUNT = 4L;
    private static final String SIGNED = "signed-refresh-token";

    @Mock private AgentTokenSigner tokenSigner;
    @Captor private ArgumentCaptor<JwtClaimsSet> claimsCaptor;

    private RefreshTokenGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new RefreshTokenGenerator(tokenSigner, EXPIRATION_SECONDS, MAX_REFRESH_COUNT);
    }

    @Test
    void generate_clientId_firstTokenOfTheClientSignedByTheSigner() {
        // setup
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        String token = generator.generate(CLIENT_ID);

        // verifications
        assertThat(token).isEqualTo(SIGNED);
        JwtClaimsSet claims = claimsCaptor.getValue();
        assertThat(claims.getSubject()).isEqualTo(CLIENT_ID);
        assertThat(claims.<Long>getClaim(REFRESH_COUNT_CLAIM)).isZero();
        assertThat(Duration.between(claims.getIssuedAt(), claims.getExpiresAt())).hasSeconds(EXPIRATION_SECONDS);
    }

    @Test
    void generate_clientId_tokenNamesNoIssuer() {
        // setup
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        generator.generate(CLIENT_ID);

        // verifications
        assertThat(claimsCaptor.getValue().getClaims()).doesNotContainKey(ISSUER_CLAIM);
        verify(tokenSigner, never()).issuer();
    }

    @Test
    void generateNext_refreshCount_nextTokenCountsOneMore() {
        // setup
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        String token = generator.generateNext(CLIENT_ID, REFRESH_COUNT);

        // verifications
        assertThat(token).isEqualTo(SIGNED);
        JwtClaimsSet claims = claimsCaptor.getValue();
        assertThat(claims.getSubject()).isEqualTo(CLIENT_ID);
        assertThat(claims.<Long>getClaim(REFRESH_COUNT_CLAIM)).isEqualTo(NEXT_REFRESH_COUNT);
        assertThat(Duration.between(claims.getIssuedAt(), claims.getExpiresAt())).hasSeconds(EXPIRATION_SECONDS);
    }

    @Test
    void generateNext_refreshCount_tokenNamesNoIssuer() {
        // setup
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        generator.generateNext(CLIENT_ID, REFRESH_COUNT);

        // verifications
        assertThat(claimsCaptor.getValue().getClaims()).doesNotContainKey(ISSUER_CLAIM);
        verify(tokenSigner, never()).issuer();
    }
}
