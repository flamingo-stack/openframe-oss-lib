package com.openframe.management.scheduler;

import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdpConfigurationSchedulerTest {

    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String SECRET_HASH = "{bcrypt}hash";
    private static final String PERSON_GRANT = "urn:openframe:params:oauth:grant-type:client-account";
    private static final String PERSON_RENEWAL_GRANT = "urn:openframe:params:oauth:grant-type:client-account-refresh";
    private static final String APPLE_NATIVE_GRANT = "urn:openframe:params:oauth:grant-type:apple-native";
    private static final String SIGNUP_TICKET_GRANT = "urn:openframe:params:oauth:grant-type:signup-ticket";

    @Mock private RegisteredClientMongoRepository registeredClientMongoRepository;
    @Mock private PasswordEncoder passwordEncoder;

    @Captor private ArgumentCaptor<MongoRegisteredClient> savedClientCaptor;

    @InjectMocks private IdpConfigurationScheduler scheduler;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(scheduler, "gatewayClientId", CLIENT_ID);
        ReflectionTestUtils.setField(scheduler, "gatewayClientSecret", CLIENT_SECRET);
        ReflectionTestUtils.setField(scheduler, "gatewayRedirectUri", "https://shared.example/oauth/callback");
        ReflectionTestUtils.setField(scheduler, "accessTokenExpirationSeconds", 900L);
        ReflectionTestUtils.setField(scheduler, "refreshTokenExpirationSeconds", 604800L);
    }

    @Test
    void initializeDefaultIdp_noClientYet_createdWithThePersonGrants() {
        // setup
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn(SECRET_HASH);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes())
                .contains(PERSON_GRANT, PERSON_RENEWAL_GRANT, APPLE_NATIVE_GRANT, SIGNUP_TICKET_GRANT,
                        "authorization_code", "refresh_token");
    }

    @Test
    void initializeDefaultIdp_clientRegisteredBeforeThePersonGrants_grantsAdded() {
        // setup
        Set<String> grantsOfToday = Set.of("authorization_code", "refresh_token", APPLE_NATIVE_GRANT,
                SIGNUP_TICKET_GRANT);
        MongoRegisteredClient registered = MongoRegisteredClient.builder()
                .clientId(CLIENT_ID)
                .clientSecret(SECRET_HASH)
                .authenticationMethods(Set.of("client_secret_basic"))
                .grantTypes(grantsOfToday)
                .build();
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes())
                .containsExactlyInAnyOrder("authorization_code", "refresh_token", APPLE_NATIVE_GRANT,
                        SIGNUP_TICKET_GRANT, PERSON_GRANT, PERSON_RENEWAL_GRANT);
    }
}
