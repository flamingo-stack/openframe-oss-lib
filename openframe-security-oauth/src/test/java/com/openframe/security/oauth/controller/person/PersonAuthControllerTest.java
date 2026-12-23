package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.service.person.PersonAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpHeaders.SET_COOKIE;

@ExtendWith(MockitoExtension.class)
class PersonAuthControllerTest {

    private static final String SIGN_IN = "/person-auth/sign-in";
    private static final String REFRESH = "/person-auth/refresh";
    private static final String SIGN_OUT = "/person-auth/sign-out";
    private static final String ADDRESS = "pat@customer.example";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String SIGN_IN_BODY = "{\"address\":\"pat@customer.example\",\"password\":\"correct horse battery staple\"}";
    private static final String SENT_REFRESH_TOKEN = "sent-refresh-token-value";
    private static final String REFRESH_BODY = "{\"refreshToken\":\"sent-refresh-token-value\"}";
    private static final String TOKENS_JSON = "{\"personToken\":\"person-token-value\","
            + "\"refreshToken\":\"refresh-token-value\",\"expiresIn\":900}";
    private static final String LOCK_END = "2026-12-23T20:15:00Z";

    @Mock
    private PersonAuthService personAuthService;

    @Captor
    private ArgumentCaptor<PersonSignInRequest> credentialsCaptor;

    @InjectMocks
    private PersonAuthController personAuthController;

    private WebTestClient webTestClient;
    private PersonTokens tokens;

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient.bindToController(personAuthController)
                .controllerAdvice(new PersonAuthExceptionHandler())
                .build();
        tokens = new PersonTokens("person-token-value", "refresh-token-value", 900);
    }

    @Test
    void signIn_serviceReturnsTokens_okWithThePersonTokenJson() {
        // setup
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(tokens));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().json(TOKENS_JSON, JsonCompareMode.STRICT);
    }

    @Test
    void signIn_addressAndPasswordInTheBody_handsThemToTheService() {
        // setup
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(tokens));

        // execution
        webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        verify(personAuthService).signIn(credentialsCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(credentialsCaptor.getValue())
                .extracting(PersonSignInRequest::getAddress, PersonSignInRequest::getPassword)
                .containsExactly(ADDRESS, PASSWORD);
    }

    @Test
    void signIn_serviceReturnsTokens_setsNoCookie() {
        // setup
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(tokens));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isOk()
                .expectHeader().doesNotExist(SET_COOKIE);
    }

    @Test
    void signIn_authServerRefusedWithItsCode_unauthorizedWithThatCodeOnly() {
        // setup
        PersonAuthRefusedException refused = new PersonAuthRefusedException(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS");
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"code\":\"WRONG_CREDENTIALS\"}", JsonCompareMode.STRICT);
    }

    @Test
    void signIn_tooManyAttempts_tooManyRequestsWithTheCodeAndTheEndOfTheLock() {
        // setup
        PersonAuthRefusedException refused =
                new PersonAuthRefusedException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", LOCK_END);
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody().json("{\"code\":\"TOO_MANY_ATTEMPTS\",\"until\":\"2026-12-23T20:15:00Z\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @EnumSource(value = PersonAuthRefusal.class, mode = EnumSource.Mode.EXCLUDE, names = "INVALID_REQUEST")
    void signIn_gatewayRefuses_statusOfTheRefusalWithItsCodeAsJson(PersonAuthRefusal refusal) {
        // setup
        PersonAuthRefusedException refused = PersonAuthRefusedException.of(refusal);
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(refusal.getStatus())
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"code\":\"" + refusal.name() + "\"}", JsonCompareMode.STRICT);
    }

    @Test
    void signIn_serviceFailsUnexpectedly_badGatewayWithUpstreamFailed() {
        // setup
        when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(new IllegalStateException("unexpected")));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGN_IN_BODY)
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(HttpStatus.BAD_GATEWAY)
                .expectBody().json("{\"code\":\"UPSTREAM_FAILED\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"password\":\"correct horse battery staple\"}",
            "{\"address\":\"\",\"password\":\"correct horse battery staple\"}",
            "{\"address\":\" \",\"password\":\"correct horse battery staple\"}",
            "{\"address\":\"pat@customer.example\"}",
            "{\"address\":\"pat@customer.example\",\"password\":\"\"}",
            "{\"address\":\"pat@customer.example\",\"password\":null}",
            "not-json",
            "[]"
    })
    void signIn_bodyWithoutAnAddressAndAPassword_badRequestAndServiceNotCalled(String body) {
        // setup
        String invalidBody = body;

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_IN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(invalidBody)
                .exchange();

        // verifications
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    @Test
    void refresh_serviceReturnsTokens_okWithThePersonTokenJson() {
        // setup
        when(personAuthService.refresh(eq(SENT_REFRESH_TOKEN), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(tokens));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(REFRESH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REFRESH_BODY)
                .exchange();

        // verifications
        response.expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json(TOKENS_JSON, JsonCompareMode.STRICT);
    }

    @Test
    void refresh_sessionEnded_unauthorizedWithSessionEnded() {
        // setup
        PersonAuthRefusedException refused = new PersonAuthRefusedException(HttpStatus.UNAUTHORIZED, "SESSION_ENDED");
        when(personAuthService.refresh(eq(SENT_REFRESH_TOKEN), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(REFRESH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REFRESH_BODY)
                .exchange();

        // verifications
        response.expectStatus().isUnauthorized()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"code\":\"SESSION_ENDED\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"refreshToken\":\"\"}", "{\"refreshToken\":\" \"}", "{\"refreshToken\":null}", "not-json"})
    void refresh_bodyWithoutARefreshToken_badRequestAndServiceNotCalled(String body) {
        // setup
        String invalidBody = body;

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(REFRESH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(invalidBody)
                .exchange();

        // verifications
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    @Test
    void signOut_serviceEndsTheSession_noContentWithoutABodyOrACookie() {
        // setup
        when(personAuthService.signOut(eq(SENT_REFRESH_TOKEN), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_OUT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REFRESH_BODY)
                .exchange();

        // verifications
        response.expectStatus().isNoContent()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().isEmpty();
    }

    @Test
    void signOut_sessionEnded_unauthorizedWithSessionEnded() {
        // setup
        PersonAuthRefusedException refused = new PersonAuthRefusedException(HttpStatus.UNAUTHORIZED, "SESSION_ENDED");
        when(personAuthService.signOut(eq(SENT_REFRESH_TOKEN), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(refused));

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_OUT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REFRESH_BODY)
                .exchange();

        // verifications
        response.expectStatus().isUnauthorized()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"code\":\"SESSION_ENDED\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"refreshToken\":\"\"}", "{\"refreshToken\":\" \"}", "not-json"})
    void signOut_bodyWithoutARefreshToken_badRequestAndServiceNotCalled(String body) {
        // setup
        String invalidBody = body;

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri(SIGN_OUT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(invalidBody)
                .exchange();

        // verifications
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }
}
