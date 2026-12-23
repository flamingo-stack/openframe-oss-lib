package com.openframe.management.scheduler;

import com.openframe.data.document.oauth.MongoRegisteredClient;
import com.openframe.data.repository.oauth.RegisteredClientMongoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdpConfigurationSchedulerClientSignInFlagTest {

    private static final String CLIENT_SIGN_IN_FLAG = "openframe.features.client-sign-in.enabled";
    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String SECRET_HASH = "{bcrypt}hash";
    private static final String APPLE_NATIVE_GRANT = "urn:openframe:params:oauth:grant-type:apple-native";
    private static final String SIGNUP_TICKET_GRANT = "urn:openframe:params:oauth:grant-type:signup-ticket";
    private static final String PERSON_GRANT = "urn:openframe:params:oauth:grant-type:client-account";
    private static final String PERSON_RENEWAL_GRANT = "urn:openframe:params:oauth:grant-type:client-account-refresh";
    private static final Set<String> GRANTS_OF_TODAY =
            Set.of("authorization_code", "refresh_token", APPLE_NATIVE_GRANT, SIGNUP_TICKET_GRANT);
    private static final Set<String> GRANTS_WITH_THE_PERSON_GRANTS = Set.of("authorization_code", "refresh_token",
            APPLE_NATIVE_GRANT, SIGNUP_TICKET_GRANT, PERSON_GRANT, PERSON_RENEWAL_GRANT);

    @Mock
    private RegisteredClientMongoRepository registeredClientMongoRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    @Captor
    private ArgumentCaptor<MongoRegisteredClient> savedClientCaptor;

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.registerBean(RegisteredClientMongoRepository.class, () -> registeredClientMongoRepository);
        context.registerBean(PasswordEncoder.class, () -> passwordEncoder);
        TestPropertyValues.of(
                "openframe.management.idp.init.enabled=true",
                "openframe.gateway.oauth.client-id=" + CLIENT_ID,
                "openframe.gateway.oauth.client-secret=" + CLIENT_SECRET,
                "openframe.gateway.oauth.redirect-uri=https://shared.example/oauth/callback",
                "security.oauth2.token.access.expiration-seconds=900",
                "security.oauth2.token.refresh.expiration-seconds=604800").applyTo(context);
        context.register(IdpConfigurationScheduler.class);
    }

    @AfterEach
    void closeContext() {
        context.close();
    }

    @Test
    void initializeDefaultIdp_flagAbsentAndNoClientYet_createdWithoutThePersonGrants() {
        // setup
        IdpConfigurationScheduler scheduler = startScheduler();
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn(SECRET_HASH);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes()).containsExactlyInAnyOrderElementsOf(GRANTS_OF_TODAY);
    }

    @Test
    void initializeDefaultIdp_flagAbsentAndClientRegisteredBeforeThePersonGrants_storedClientNotTouched() {
        // setup
        IdpConfigurationScheduler scheduler = startScheduler();
        MongoRegisteredClient registered = registeredClientWith(GRANTS_OF_TODAY);
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository, never()).save(any(MongoRegisteredClient.class));
        assertThat(registered.getGrantTypes()).containsExactlyInAnyOrderElementsOf(GRANTS_OF_TODAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "yes", "on", "1", "enabled"})
    void initializeDefaultIdp_flagIsNotTrueAndNoClientYet_createdWithoutThePersonGrants(String flagValue) {
        // setup
        TestPropertyValues.of(CLIENT_SIGN_IN_FLAG + "=" + flagValue).applyTo(context);
        IdpConfigurationScheduler scheduler = startScheduler();
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn(SECRET_HASH);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes()).containsExactlyInAnyOrderElementsOf(GRANTS_OF_TODAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "yes", "on", "1", "enabled"})
    void initializeDefaultIdp_flagIsNotTrueAndClientRegisteredBeforeThePersonGrants_storedClientNotTouched(String flagValue) {
        // setup
        TestPropertyValues.of(CLIENT_SIGN_IN_FLAG + "=" + flagValue).applyTo(context);
        IdpConfigurationScheduler scheduler = startScheduler();
        MongoRegisteredClient registered = registeredClientWith(GRANTS_OF_TODAY);
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository, never()).save(any(MongoRegisteredClient.class));
    }

    @Test
    void initializeDefaultIdp_flagAbsentAndClientAlreadyListsThePersonGrants_grantsKeptAndClientNotSaved() {
        // setup
        IdpConfigurationScheduler scheduler = startScheduler();
        MongoRegisteredClient registered = registeredClientWith(GRANTS_WITH_THE_PERSON_GRANTS);
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository, never()).save(any(MongoRegisteredClient.class));
        assertThat(registered.getGrantTypes()).containsExactlyInAnyOrderElementsOf(GRANTS_WITH_THE_PERSON_GRANTS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE"})
    void initializeDefaultIdp_flagTrueAndNoClientYet_createdWithThePersonGrants(String flagValue) {
        // setup
        TestPropertyValues.of(CLIENT_SIGN_IN_FLAG + "=" + flagValue).applyTo(context);
        IdpConfigurationScheduler scheduler = startScheduler();
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn(SECRET_HASH);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes())
                .containsExactlyInAnyOrderElementsOf(GRANTS_WITH_THE_PERSON_GRANTS);
    }

    @Test
    void initializeDefaultIdp_flagTrueAndClientRegisteredBeforeThePersonGrants_personGrantsAdded() {
        // setup
        TestPropertyValues.of(CLIENT_SIGN_IN_FLAG + "=true").applyTo(context);
        IdpConfigurationScheduler scheduler = startScheduler();
        MongoRegisteredClient registered = registeredClientWith(GRANTS_OF_TODAY);
        when(registeredClientMongoRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(registered));
        when(passwordEncoder.matches(CLIENT_SECRET, SECRET_HASH)).thenReturn(true);

        // execution
        scheduler.initializeDefaultIdp();

        // verifications
        verify(registeredClientMongoRepository).save(savedClientCaptor.capture());
        assertThat(savedClientCaptor.getValue().getGrantTypes())
                .containsExactlyInAnyOrderElementsOf(GRANTS_WITH_THE_PERSON_GRANTS);
    }

    private IdpConfigurationScheduler startScheduler() {
        context.refresh();
        return context.getBean(IdpConfigurationScheduler.class);
    }

    private static MongoRegisteredClient registeredClientWith(Set<String> grants) {
        return MongoRegisteredClient.builder()
                .clientId(CLIENT_ID)
                .clientSecret(SECRET_HASH)
                .authenticationMethods(Set.of("client_secret_basic"))
                .grantTypes(grants)
                .build();
    }
}
