package com.openframe.management.scheduler;

import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdpConfigurationSchedulerUpToDateClientTest {

    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String SECRET_HASH = "{bcrypt}hash";
    private static final Set<String> GRANTS_WITH_THE_PERSON_GRANTS = Set.of(
            "authorization_code",
            "refresh_token",
            "urn:openframe:params:oauth:grant-type:apple-native",
            "urn:openframe:params:oauth:grant-type:signup-ticket",
            "urn:openframe:params:oauth:grant-type:client-account",
            "urn:openframe:params:oauth:grant-type:client-account-refresh");

    @Mock
    private RegisteredClientMongoRepository registeredClientMongoRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private IdpConfigurationScheduler scheduler;

    private MongoRegisteredClient registered;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(scheduler, "gatewayClientId", CLIENT_ID);
        ReflectionTestUtils.setField(scheduler, "gatewayClientSecret", CLIENT_SECRET);
        registered = MongoRegisteredClient.builder()
                .clientId(CLIENT_ID)
                .clientSecret(SECRET_HASH)
                .authenticationMethods(Set.of("client_secret_basic"))
                .grantTypes(GRANTS_WITH_THE_PERSON_GRANTS)
                .build();
    }

    @Test
    void initializeDefaultIdp_clientAlreadyListsThePersonGrantsAndNothingElseDiffers_notSavedAgain() {
        // setup
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository, never()).save(any(MongoRegisteredClient.class));
    }
}
