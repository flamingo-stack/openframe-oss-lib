package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.service.person.PersonAuthService;
import com.openframe.security.oauth.service.person.PersonPasswordChange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.SET_COOKIE;

@ExtendWith(MockitoExtension.class)
class PersonAuthControllerPasswordTest {

    private static final String PASSWORD = "/person-auth/password";
    private static final String X_PERSON_TOKEN = "X-Person-Token";
    private static final String PERSON_TOKEN = "person-token-value";
    private static final String CURRENT_PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new long passphrase";
    private static final String PASSWORD_BODY = "{\"currentPassword\":\"correct horse battery staple\","
            + "\"newPassword\":\"a brand new long passphrase\"}";
    private static final String LOCK_END = "2026-12-23T20:15:00Z";

    @Mock
    private PersonAuthService personAuthService;

    @Captor
    private ArgumentCaptor<PersonPasswordChange> changeCaptor;

    @InjectMocks
    private PersonAuthController personAuthController;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient.bindToController(personAuthController)
                .controllerAdvice(new PersonAuthExceptionHandler())
                .build();
    }

    @Test
    void changePassword_serviceChangesThePassword_noContentWithoutABodyOrACookie() {
        // setup
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        response.expectStatus().isNoContent()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().isEmpty();
    }

    @Test
    void changePassword_personTokenHeaderAndBothPasswords_handsThemToTheService() {
        // setup
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        verify(personAuthService).changePassword(changeCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(changeCaptor.getValue())
                .extracting(PersonPasswordChange::getPersonToken, PersonPasswordChange::getCurrentPassword,
                        PersonPasswordChange::getNewPassword)
                .containsExactly(PERSON_TOKEN, CURRENT_PASSWORD, NEW_PASSWORD);
    }

    @Test
    void changePassword_noPersonTokenHeader_handsAnEmptyPersonTokenToTheService() {
        // setup
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        webTestClient.post().uri(PASSWORD)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        verify(personAuthService).changePassword(changeCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(changeCaptor.getValue().getPersonToken()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"currentPassword\":\"correct horse battery staple\"}",
            "{\"currentPassword\":\"correct horse battery staple\",\"newPassword\":\"\"}",
            "{\"currentPassword\":\"correct horse battery staple\",\"newPassword\":\" \"}",
            "{\"currentPassword\":\"correct horse battery staple\",\"newPassword\":null}",
            "{\"newPassword\":\"a brand new long passphrase\"}"
    })
    void changePassword_bodyWithoutOneOfThePasswords_passedOnForTheAuthServerToDecide(String body) {
        // setup
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();

        // verifications
        response.expectStatus().isNoContent();
        verify(personAuthService).changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class));
    }

    @ParameterizedTest
    @MethodSource("refusalsWithTheirStatus")
    void changePassword_serviceRefuses_statusOfTheRefusalWithItsCodeOnly(HttpStatus status, String code) {
        // setup
        PersonAuthRefusedException refused = new PersonAuthRefusedException(status, code);
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(status)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"code\":\"" + code + "\"}", JsonCompareMode.STRICT);
    }

    @Test
    void changePassword_tooManyAttempts_tooManyRequestsWithTheCodeAndTheEndOfTheLock() {
        // setup
        PersonAuthRefusedException refused =
                new PersonAuthRefusedException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", LOCK_END);
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody().json("{\"code\":\"TOO_MANY_ATTEMPTS\",\"until\":\"2026-12-23T20:15:00Z\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @EnumSource(value = PersonAuthRefusal.class, mode = EnumSource.Mode.EXCLUDE, names = "INVALID_REQUEST")
    void changePassword_gatewayRefuses_statusOfTheRefusalWithItsCodeAsJson(PersonAuthRefusal refusal) {
        // setup
        PersonAuthRefusedException refused = PersonAuthRefusedException.of(refusal);
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(refusal.getStatus())
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().json("{\"code\":\"" + refusal.name() + "\"}", JsonCompareMode.STRICT);
    }

    @Test
    void changePassword_serviceFailsUnexpectedly_badGatewayWithUpstreamFailed() {
        // setup
        when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(new IllegalStateException("unexpected")));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PASSWORD_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.BAD_GATEWAY)
                .expectBody().json("{\"code\":\"UPSTREAM_FAILED\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-json", "[]", "\"text\""})
    void changePassword_bodyIsNotAJsonObject_badRequestAndServiceNotCalled(String body) {
        // setup
        WebTestClient.RequestHeadersSpec<?> call = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body);

        // execution
        WebTestClient.ResponseSpec response = call.exchange();

        // verifications
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    @Test
    void changePassword_noBody_badRequestAndServiceNotCalled() {
        // setup
        WebTestClient.RequestHeadersSpec<?> call = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON);

        // execution
        WebTestClient.ResponseSpec response = call.exchange();

        // verifications
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    @Test
    void changePassword_bodySentAsPlainText_unsupportedMediaTypeAndServiceNotCalled() {
        // setup
        WebTestClient.RequestHeadersSpec<?> call = webTestClient.post().uri(PASSWORD)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.TEXT_PLAIN)
                .bodyValue(PASSWORD_BODY);

        // execution
        WebTestClient.ResponseSpec response = call.exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .expectBody().json("{\"code\":\"UNSUPPORTED_MEDIA_TYPE\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    private static Stream<Arguments> refusalsWithTheirStatus() {
        return Stream.of(
                Arguments.of(HttpStatus.UNAUTHORIZED, "SESSION_ENDED"),
                Arguments.of(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS"),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_SHORT"),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG"),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_COMMON"),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_BLANK"));
    }
}
