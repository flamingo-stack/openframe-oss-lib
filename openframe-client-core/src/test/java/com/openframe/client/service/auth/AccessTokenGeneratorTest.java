package com.openframe.client.service.auth;

import com.openframe.data.document.oauth.OAuthClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;

import java.net.URL;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessTokenGeneratorTest {

    private static final int EXPIRATION_SECONDS = 3600;
    private static final String ISSUER = "https://auth.example/tenant-a";
    private static final String CLIENT_ID = "agent_machine-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String GRANT_TYPE = "client_credentials";
    private static final String[] ROLES = {"AGENT"};
    private static final String SIGNED = "signed-access-token";

    @Mock private AgentTokenSigner tokenSigner;
    @Captor private ArgumentCaptor<JwtClaimsSet> claimsCaptor;

    private AccessTokenGenerator generator;
    private OAuthClient client;

    @BeforeEach
    void setUp() {
        generator = new AccessTokenGenerator(tokenSigner, EXPIRATION_SECONDS);
        client = new OAuthClient();
        client.setClientId(CLIENT_ID);
        client.setMachineId(MACHINE_ID);
        client.setRoles(ROLES);
    }

    @Test
    void generate_client_tokenTheSignerReturnsForItsClaims() {
        // setup
        when(tokenSigner.issuer()).thenReturn(ISSUER);
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        String token = generator.generate(client, GRANT_TYPE);

        // verifications
        assertThat(token).isEqualTo(SIGNED);
        JwtClaimsSet claims = claimsCaptor.getValue();
        assertThat(claims.getSubject()).isEqualTo(CLIENT_ID);
        assertThat(claims.<String>getClaim("machine_id")).isEqualTo(MACHINE_ID);
        assertThat(claims.<String>getClaim("grant_type")).isEqualTo(GRANT_TYPE);
        assertThat(claims.<String[]>getClaim("roles")).isEqualTo(ROLES);
        assertThat(Duration.between(claims.getIssuedAt(), claims.getExpiresAt())).hasSeconds(EXPIRATION_SECONDS);
    }

    @Test
    void generate_client_issuerIsTheOneTheSignerNames() {
        // setup
        when(tokenSigner.issuer()).thenReturn(ISSUER);
        when(tokenSigner.sign(claimsCaptor.capture())).thenReturn(SIGNED);

        // execution
        generator.generate(client, GRANT_TYPE);

        // verifications
        verify(tokenSigner).issuer();
        URL issuer = claimsCaptor.getValue().getIssuer();
        assertThat(issuer).hasToString(ISSUER);
    }
}
