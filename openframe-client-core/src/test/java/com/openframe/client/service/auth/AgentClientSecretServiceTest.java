package com.openframe.client.service.auth;

import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static com.openframe.core.exception.ErrorCode.CLIENT_SECRET_INVALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentClientSecretServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String CLIENT_ID = "agent_machine-1";
    private static final String OLD_SECRET = "ooooooooooooooooooooooooooooooooooooooooooo";
    private static final String NEW_SECRET = "nnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnnn";
    private static final String NEXT_SECRET = "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx";
    private static final Instant EARLIER_CUTOFF = Instant.parse("2026-12-01T10:00:00Z");

    @Mock private OAuthClientRepository clientRepository;
    @Mock private ClientSecretValidator clientSecretValidator;
    @Mock private AgentAudit agentAudit;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private AgentClientSecretService service;
    private OAuthClient client;
    private Jwt deviceToken;

    @BeforeEach
    void setUp() {
        service = new AgentClientSecretService(clientRepository, passwordEncoder, clientSecretValidator, agentAudit);
        client = new OAuthClient();
        client.setClientId(CLIENT_ID);
        client.setMachineId(MACHINE_ID);
        client.setClientSecret(passwordEncoder.encode(OLD_SECRET));
        deviceToken = tokenWith(List.of("AGENT"), MACHINE_ID);
    }

    @Test
    void replace_newSecretWithTheCurrentOne_storesTheNewSecretHash() {
        // setup
        stubKnownClient();
        auditRunsTheReplacement();

        // execution
        service.replace(deviceToken, OLD_SECRET, NEW_SECRET);

        // verifications
        verify(clientRepository).save(client);
        verify(clientSecretValidator).validate(client, OLD_SECRET, AuditVia.SECRET_REPLACE);
        assertThat(passwordEncoder.matches(NEW_SECRET, client.getClientSecret())).isTrue();
        assertThat(passwordEncoder.matches(OLD_SECRET, client.getClientSecret())).isFalse();
    }

    @Test
    void replace_newSecretWithTheCurrentOne_setsTheCutoffToTheNextWholeSecond() {
        // setup
        stubKnownClient();
        auditRunsTheReplacement();
        Instant startedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        // execution
        service.replace(deviceToken, OLD_SECRET, NEW_SECRET);

        // verifications
        Instant latestCutoff = Instant.now().plusSeconds(1);
        Instant cutoff = client.getRefreshTokensNotBefore();
        assertThat(cutoff)
                .isAfterOrEqualTo(startedAt)
                .isBeforeOrEqualTo(latestCutoff)
                .isEqualTo(cutoff.truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void replace_newSecretWithTheCurrentOne_isAuditedForTheTokenMachine() {
        // setup
        stubKnownClient();

        // execution
        service.replace(deviceToken, OLD_SECRET, NEW_SECRET);

        // verifications
        verify(agentAudit).replaceClientSecret(eq(MACHINE_ID), isA(Runnable.class));
        verify(clientRepository).findByMachineId(MACHINE_ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {OLD_SECRET, "wrong-secret"})
    void replace_sameSecretAgain_answersWithoutCheckingTheHeaderOrChangingAnything(String currentSecret) {
        // setup
        client.setClientSecret(passwordEncoder.encode(NEW_SECRET));
        client.setRefreshTokensNotBefore(EARLIER_CUTOFF);
        String storedHash = client.getClientSecret();
        stubKnownClient();

        // execution
        service.replace(deviceToken, currentSecret, NEW_SECRET);

        // verifications
        verifyNoInteractions(clientSecretValidator, agentAudit);
        verify(clientRepository, never()).save(client);
        assertThat(client.getRefreshTokensNotBefore()).isEqualTo(EARLIER_CUTOFF);
        assertThat(client.getClientSecret()).isEqualTo(storedHash);
    }

    @Test
    void replace_differentSecretAfterAReplacement_replacesItAgainAndMovesTheCutoff() {
        // setup
        client.setClientSecret(passwordEncoder.encode(NEW_SECRET));
        client.setRefreshTokensNotBefore(EARLIER_CUTOFF);
        stubKnownClient();
        auditRunsTheReplacement();

        // execution
        service.replace(deviceToken, NEW_SECRET, NEXT_SECRET);

        // verifications
        verify(clientRepository).save(client);
        assertThat(passwordEncoder.matches(NEXT_SECRET, client.getClientSecret())).isTrue();
        assertThat(client.getRefreshTokensNotBefore()).isAfter(EARLIER_CUTOFF);
    }

    @Test
    void replace_currentSecretRefused_storesNothing() {
        // setup
        stubKnownClient();
        String storedHash = client.getClientSecret();
        InvalidClientSecretException refusal = new InvalidClientSecretException(CLIENT_SECRET_INVALID,
                "Invalid client secret");
        doThrow(refusal).when(clientSecretValidator).validate(client, "wrong-secret", AuditVia.SECRET_REPLACE);

        // execution
        InvalidClientSecretException thrown = assertThrows(InvalidClientSecretException.class,
                () -> service.replace(deviceToken, "wrong-secret", NEW_SECRET));

        // verifications
        assertThat(thrown).hasMessage("Invalid client secret");
        verifyNoInteractions(agentAudit);
        verify(clientRepository, never()).save(client);
        assertThat(client.getClientSecret()).isEqualTo(storedHash);
        assertThat(client.getRefreshTokensNotBefore()).isNull();
    }

    @Test
    void replace_noClientForTheTokenMachine_refused() {
        // setup
        when(clientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        InvalidClientSecretException thrown = assertThrows(InvalidClientSecretException.class,
                () -> service.replace(deviceToken, OLD_SECRET, NEW_SECRET));

        // verifications
        assertThat(thrown).hasMessage("Invalid client secret");
        verifyNoInteractions(clientSecretValidator, agentAudit);
    }

    @Test
    void replace_noToken_refusedWithoutLookingUpAClient() {
        // execution
        UnauthorizedException thrown = assertThrows(UnauthorizedException.class,
                () -> service.replace(null, OLD_SECRET, NEW_SECRET));

        // verifications
        assertThat(thrown).hasMessage("A device access token is required");
        verifyNoInteractions(clientRepository, clientSecretValidator, agentAudit);
    }

    @Test
    void replace_userToken_refusedWithoutLookingUpAClient() {
        // setup
        Jwt userToken = tokenWith(List.of("ADMIN"), MACHINE_ID);

        // execution
        UnauthorizedException thrown = assertThrows(UnauthorizedException.class,
                () -> service.replace(userToken, OLD_SECRET, NEW_SECRET));

        // verifications
        assertThat(thrown).hasMessage("A device access token is required");
        verifyNoInteractions(clientRepository, clientSecretValidator, agentAudit);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void replace_agentTokenWithoutMachineId_refusedWithoutLookingUpAClient(String machineId) {
        // setup
        Jwt token = tokenWith(List.of("AGENT"), machineId);

        // execution
        UnauthorizedException thrown = assertThrows(UnauthorizedException.class,
                () -> service.replace(token, OLD_SECRET, NEW_SECRET));

        // verifications
        assertThat(thrown).hasMessage("A device access token is required");
        verifyNoInteractions(clientRepository, clientSecretValidator, agentAudit);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-12-21T12:00:00.300Z, 2026-12-21T12:00:01Z",
            "2026-12-21T12:00:00.000000001Z, 2026-12-21T12:00:01Z",
            "2026-12-21T12:00:00.999Z, 2026-12-21T12:00:01Z",
            "2026-12-21T12:00:00Z, 2026-12-21T12:00:00Z"
    })
    void cutoffAt_replacementTime_roundedUpToTheWholeSecond(String replacedAt, String expectedCutoff) {
        // setup
        Instant replacement = Instant.parse(replacedAt);

        // execution
        Instant cutoff = AgentClientSecretService.cutoffAt(replacement);

        // verifications
        assertThat(cutoff).isEqualTo(expectedCutoff);
    }

    private void stubKnownClient() {
        when(clientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
    }

    private void auditRunsTheReplacement() {
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(agentAudit).replaceClientSecret(eq(MACHINE_ID), isA(Runnable.class));
    }

    private static Jwt tokenWith(List<String> roles, String machineId) {
        Jwt.Builder token = Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(CLIENT_ID)
                .claim("roles", roles);
        if (machineId != null) {
            token.claim("machine_id", machineId);
        }
        return token.build();
    }
}
