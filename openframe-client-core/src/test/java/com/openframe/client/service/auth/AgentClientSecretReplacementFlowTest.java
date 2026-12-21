package com.openframe.client.service.auth;

import com.openframe.client.dto.AgentTokenResponse;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.openframe.client.service.AgentAuthService.CLIENT_CREDENTIALS_GRANT_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentClientSecretReplacementFlowTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String CLIENT_ID = "agent_machine-1";
    private static final String OLD_SECRET = "ooooooooooooooooooooooooooooooooooooooooooo";
    private static final String NEW_SECRET = "nnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnn";
    private static final String NEXT_SECRET = "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx";

    @Mock private OAuthClientRepository clientRepository;
    @Mock private AccessTokenGenerator accessTokenGenerator;
    @Mock private RefreshTokenGenerator refreshTokenGenerator;
    @Mock private AgentAudit agentAudit;
    @Mock private MachineTokenGuard machineTokenGuard;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private ClientSecretValidator clientSecretValidator;
    private AgentClientSecretService secretService;
    private ClientCredentialsHandler clientCredentialsHandler;
    private OAuthClient client;
    private Jwt deviceToken;

    @BeforeEach
    void setUp() {
        clientSecretValidator = new ClientSecretValidator(passwordEncoder, agentAudit);
        secretService = new AgentClientSecretService(clientRepository, passwordEncoder, clientSecretValidator,
                agentAudit);
        clientCredentialsHandler = new ClientCredentialsHandler(clientRepository, passwordEncoder, accessTokenGenerator,
                refreshTokenGenerator, agentAudit, machineTokenGuard);
        client = new OAuthClient();
        client.setClientId(CLIENT_ID);
        client.setMachineId(MACHINE_ID);
        client.setClientSecret(passwordEncoder.encode(OLD_SECRET));
        deviceToken = Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(CLIENT_ID)
                .claim("roles", List.of("AGENT"))
                .claim("machine_id", MACHINE_ID)
                .build();
    }

    @Test
    void clientCredentials_oldSecretAfterTheReplacement_refused() {
        // setup
        replaceTheSecret();
        when(clientRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(client));

        // execution
        BadRequestException thrown = assertThrows(BadRequestException.class,
                () -> clientCredentialsHandler.handle(CLIENT_ID, OLD_SECRET));

        // verifications
        assertThat(thrown).hasMessage("Invalid client secret");
        verifyNoInteractions(accessTokenGenerator, refreshTokenGenerator);
    }

    @Test
    void clientCredentials_newSecretAfterTheReplacement_issuesTokens() {
        // setup
        replaceTheSecret();
        when(clientRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(client));
        when(accessTokenGenerator.generate(client, CLIENT_CREDENTIALS_GRANT_TYPE)).thenReturn("access");
        when(refreshTokenGenerator.generate(CLIENT_ID)).thenReturn("refresh");

        // execution
        AgentTokenResponse response = clientCredentialsHandler.handle(CLIENT_ID, NEW_SECRET);

        // verifications
        assertThat(response.getAccessToken()).isEqualTo("access");
        assertThat(response.getRefreshToken()).isEqualTo("refresh");
    }

    @Test
    void reinstallSecretCheck_oldSecretAfterTheReplacement_refused() {
        // setup
        replaceTheSecret();

        // execution
        InvalidClientSecretException thrown = assertThrows(InvalidClientSecretException.class,
                () -> clientSecretValidator.validate(client, OLD_SECRET, AuditVia.REINSTALL));

        // verifications
        assertThat(thrown).hasMessage("Invalid client secret");
    }

    @Test
    void reinstallSecretCheck_newSecretAfterTheReplacement_passes() {
        // setup
        replaceTheSecret();

        // execution
        clientSecretValidator.validate(client, NEW_SECRET, AuditVia.REINSTALL);

        // verifications
        verify(agentAudit, never()).recordSecretRefused(eq(MACHINE_ID), eq(AuditVia.REINSTALL),
                isA(InvalidClientSecretException.class));
    }

    @ParameterizedTest
    @CsvSource(value = {
            "NULL, Client secret is empty",
            "'', Client secret is empty",
            "wrong-secret, Invalid client secret",
            OLD_SECRET + ", Invalid client secret"
    }, nullValues = "NULL")
    void replace_differentSecretWithoutTheCurrentOne_refusedRecordedAndNothingStored(String currentSecret,
                                                                                     String expectedMessage) {
        // setup
        replaceTheSecret();
        String storedHash = client.getClientSecret();
        Instant storedCutoff = client.getRefreshTokensNotBefore();

        // execution
        InvalidClientSecretException thrown = assertThrows(InvalidClientSecretException.class,
                () -> secretService.replace(deviceToken, currentSecret, NEXT_SECRET));

        // verifications
        assertThat(thrown).hasMessage(expectedMessage);
        verify(agentAudit).recordSecretRefused(MACHINE_ID, AuditVia.SECRET_REPLACE, thrown);
        verify(clientRepository).save(client);
        assertThat(client.getClientSecret()).isEqualTo(storedHash);
        assertThat(client.getRefreshTokensNotBefore()).isEqualTo(storedCutoff);
    }

    @Test
    void replace_retryAfterALostResponseWithTheOldSecretInTheHeader_succeedsWithoutChanges() {
        // setup
        replaceTheSecret();
        String storedHash = client.getClientSecret();

        // execution
        secretService.replace(deviceToken, OLD_SECRET, NEW_SECRET);

        // verifications
        assertThat(client.getClientSecret()).isEqualTo(storedHash);
    }

    private void replaceTheSecret() {
        when(clientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(agentAudit).replaceClientSecret(eq(MACHINE_ID), isA(Runnable.class));
        secretService.replace(deviceToken, OLD_SECRET, NEW_SECRET);
    }
}
