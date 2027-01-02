package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonAuthServicePasswordTest {

    private static final String PERSON_TOKEN = "person-token-value";
    private static final String CURRENT_PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new long passphrase";
    private static final String PASSWORD_OF_256_CHARACTERS = "p".repeat(256);
    private static final String PASSWORD_OF_257_CHARACTERS = "p".repeat(257);

    @Mock
    private DeviceTokenCheck deviceTokenCheck;
    @Mock
    private PersonTokenClient personTokenClient;

    @InjectMocks
    private PersonAuthService personAuthService;

    private ServerHttpRequest request;
    private CheckedDevice device;

    @BeforeEach
    void setUp() {
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/password").build();
        device = new CheckedDevice("tenant-1", "machine-1");
    }

    @Test
    void changePassword_deviceCheckedAndPersonTokenSent_authServerAskedForTheCheckedDevice() {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, CURRENT_PASSWORD, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.changePassword(device, change, request)).thenReturn(Mono.empty());

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed).verifyComplete();
        verify(personTokenClient).changePassword(device, change, request);
    }

    @Test
    void changePassword_deviceRefused_authServerNotAsked() {
        // setup
        PersonAuthRefusedException deviceRefused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
        PersonPasswordChange change = changeOf(PERSON_TOKEN, CURRENT_PASSWORD, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void changePassword_deviceRefusedAndNoPersonToken_deviceRefusalComesFirst() {
        // setup
        PersonAuthRefusedException deviceRefused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
        PersonPasswordChange change = changeOf("", CURRENT_PASSWORD, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\t"})
    void changePassword_noPersonToken_sessionEndedAndAuthServerNotAsked(String personToken) {
        // setup
        PersonPasswordChange change = changeOf(personToken, CURRENT_PASSWORD, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "SESSION_ENDED"))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void changePassword_newPasswordLongerThan256Characters_passwordTooLongAndAuthServerNotAsked() {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, CURRENT_PASSWORD, PASSWORD_OF_257_CHARACTERS);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG"))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void changePassword_currentPasswordLongerThan256Characters_wrongCredentialsAndAuthServerNotAsked() {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, PASSWORD_OF_257_CHARACTERS, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS"))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void changePassword_bothPasswordsLongerThan256Characters_wrongCredentialsLikeTheAuthServersOrder() {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, PASSWORD_OF_257_CHARACTERS, PASSWORD_OF_257_CHARACTERS);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS"))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @Test
    void changePassword_bothPasswordsOfExactly256Characters_passedOnToTheAuthServer() {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, PASSWORD_OF_256_CHARACTERS, PASSWORD_OF_256_CHARACTERS);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.changePassword(device, change, request)).thenReturn(Mono.empty());

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed).verifyComplete();
        verify(personTokenClient).changePassword(device, change, request);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void changePassword_missingOrBlankNewPassword_passedOnForTheAuthServerToRefuse(String newPassword) {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, CURRENT_PASSWORD, newPassword);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.changePassword(device, change, request)).thenReturn(Mono.empty());

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed).verifyComplete();
        verify(personTokenClient).changePassword(device, change, request);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {""})
    void changePassword_missingCurrentPassword_passedOnForTheAuthServerToRefuse(String currentPassword) {
        // setup
        PersonPasswordChange change = changeOf(PERSON_TOKEN, currentPassword, NEW_PASSWORD);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.changePassword(device, change, request)).thenReturn(Mono.empty());

        // execution
        Mono<Void> changed = personAuthService.changePassword(change, request);

        // verifications
        StepVerifier.create(changed).verifyComplete();
        verify(personTokenClient).changePassword(device, change, request);
    }

    private static PersonPasswordChange changeOf(String personToken, String currentPassword, String newPassword) {
        return PersonPasswordChange.builder()
                .personToken(personToken)
                .currentPassword(currentPassword)
                .newPassword(newPassword)
                .build();
    }
}
