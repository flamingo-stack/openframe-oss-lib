package com.openframe.authz.service.auth;

import com.openframe.data.document.oauth.MongoOAuth2Authorization;
import com.openframe.data.document.oauth.RetiredRefreshToken;
import com.openframe.data.repository.oauth.MongoOAuth2AuthorizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MongoAuthorizationServiceCrossingSavesTest {

    private static final String ID = "authorization-1";
    private static final String FIRST_TOKEN = "token-0";
    private static final String TOKEN_OF_THE_OTHER_RENEWAL = "token-1";
    private static final String NEW_TOKEN = "token-2";
    private static final long GRACE_SECONDS = 60;
    private static final int WRITES_TRIED = 5;
    private static final Duration TOKEN_LIFE = Duration.ofDays(7);
    private static final RegisteredClient CLIENT = RegisteredClient.withId("client-1")
            .clientId("client")
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
            .build();

    @Mock private MongoOAuth2AuthorizationRepository repository;
    @Mock private RegisteredClientRepository clients;

    @Captor private ArgumentCaptor<MongoOAuth2Authorization> written;

    @InjectMocks private MongoAuthorizationService service;

    private OAuth2Authorization renewal;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "refreshTokenGraceSeconds", GRACE_SECONDS);
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(TOKEN_LIFE);
        OAuth2RefreshToken newToken = new OAuth2RefreshToken(NEW_TOKEN, issuedAt, expiresAt);
        renewal = OAuth2Authorization.withRegisteredClient(CLIENT)
                .id(ID)
                .principalName("person-1")
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .token(newToken)
                .build();
    }

    @Test
    void save_rowUnchangedSinceItWasRead_writtenOnceAndNeverUnconditionally() {
        // setup
        MongoOAuth2Authorization stored = rowHolding(FIRST_TOKEN);
        when(repository.findOnPrimaryById(ID)).thenReturn(Optional.of(stored));
        when(repository.replaceIfRefreshTokenIs(eq(FIRST_TOKEN), any(MongoOAuth2Authorization.class)))
                .thenReturn(true);

        // execution
        service.save(renewal);

        // verifications
        verify(repository).replaceIfRefreshTokenIs(eq(FIRST_TOKEN), written.capture());
        verify(repository, never()).save(any(MongoOAuth2Authorization.class));
        assertThat(written.getValue().getRefreshTokenValue()).isEqualTo(NEW_TOKEN);
    }

    @Test
    void save_anotherRenewalWroteFirst_readAgainAndItsTokenRetired() {
        // setup
        MongoOAuth2Authorization stored = rowHolding(FIRST_TOKEN);
        MongoOAuth2Authorization storedByTheOther = rowHolding(TOKEN_OF_THE_OTHER_RENEWAL);
        when(repository.findOnPrimaryById(ID)).thenReturn(Optional.of(stored), Optional.of(storedByTheOther));
        when(repository.replaceIfRefreshTokenIs(eq(FIRST_TOKEN), any(MongoOAuth2Authorization.class)))
                .thenReturn(false);
        when(repository.replaceIfRefreshTokenIs(eq(TOKEN_OF_THE_OTHER_RENEWAL), any(MongoOAuth2Authorization.class)))
                .thenReturn(true);

        // execution
        service.save(renewal);

        // verifications
        verify(repository).replaceIfRefreshTokenIs(eq(TOKEN_OF_THE_OTHER_RENEWAL), written.capture());
        assertThat(written.getValue().getRetiredRefreshTokens())
                .extracting(RetiredRefreshToken::value)
                .containsExactly(TOKEN_OF_THE_OTHER_RENEWAL);
    }

    @Test
    void save_rowKeepsChanging_failsAfterFiveTries() {
        // setup
        MongoOAuth2Authorization stored = rowHolding(FIRST_TOKEN);
        when(repository.findOnPrimaryById(ID)).thenReturn(Optional.of(stored));
        when(repository.replaceIfRefreshTokenIs(eq(FIRST_TOKEN), any(MongoOAuth2Authorization.class)))
                .thenReturn(false);

        // execution
        OptimisticLockingFailureException failure =
                assertThrows(OptimisticLockingFailureException.class, () -> service.save(renewal));

        // verifications
        assertThat(failure).hasMessage("Authorization authorization-1 kept changing while it was saved");
        verify(repository, times(WRITES_TRIED))
                .replaceIfRefreshTokenIs(eq(FIRST_TOKEN), any(MongoOAuth2Authorization.class));
    }

    @Test
    void save_noRowYet_savedOnce() {
        // setup
        when(repository.findOnPrimaryById(ID)).thenReturn(Optional.empty());

        // execution
        service.save(renewal);

        // verifications
        verify(repository).save(written.capture());
        assertThat(written.getValue().getRetiredRefreshTokens()).isNull();
    }

    private static MongoOAuth2Authorization rowHolding(String refreshToken) {
        return MongoOAuth2Authorization.builder().id(ID).refreshTokenValue(refreshToken).build();
    }
}
