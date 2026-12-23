package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.HOST;

@ExtendWith(MockitoExtension.class)
class PersonTokenClientSignInTest {

    private static final String AUTH_SERVER_URL = "http://auth-server:9013/sas";
    private static final String AUTHORIZE_URL = "https://shared.example.com/sas";
    private static final String SHARED_HOST = "shared.example.com";
    private static final String TENANT_HOST = "acme.example.com";
    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "s3cr+t:value";
    private static final String GATEWAY_CLIENT_BASIC = "Basic " + Base64.getEncoder()
            .encodeToString("openframe-gateway:s3cr%2Bt%3Avalue".getBytes(StandardCharsets.UTF_8));
    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ADDRESS = "pat@customer.example";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String CLIENT_ACCOUNT_GRANT = "urn:openframe:params:oauth:grant-type:client-account";
    private static final String PERSON_TOKEN = "person-token-value";
    private static final String REFRESH_TOKEN = "refresh-token-value";
    private static final String TOKENS_ANSWER = "{\"access_token\":\"person-token-value\","
            + "\"refresh_token\":\"refresh-token-value\",\"token_type\":\"Bearer\",\"expires_in\":900}";
    private static final String LOCK_END = "2026-12-23T20:15:00Z";
    private static final String X_FORWARDED_HOST = "X-Forwarded-Host";
    private static final String X_CLIENT_IP = "X-Client-Ip";
    private static final String SENDER_ADDRESS = "203.0.113.7";

    @Mock
    private ForwardedHeadersContributor forwardedHeadersContributor;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger clientLogger = (Logger) LoggerFactory.getLogger(PersonTokenClient.class);
    private CheckedDevice device;
    private PersonSignInRequest credentials;
    private ServerHttpRequest request;

    @BeforeEach
    void setUp() {
        logAppender.start();
        clientLogger.addAppender(logAppender);
        device = new CheckedDevice(TENANT_ID, MACHINE_ID);
        credentials = new PersonSignInRequest();
        credentials.setAddress(ADDRESS);
        credentials.setPassword(PASSWORD);
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in")
                .header(HOST, TENANT_HOST)
                .build();
    }

    @AfterEach
    void detachAppender() {
        clientLogger.detachAppender(logAppender);
    }

    @Test
    void signIn_authServerAnswersTokens_personTokens() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectNext(new PersonTokens(PERSON_TOKEN, REFRESH_TOKEN, 900))
                .verifyComplete();
    }

    @Test
    void signIn_checkedDevice_redeemsTheClientAccountGrantAtTheMspsTokenEndpoint() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).block();

        // verifications
        assertThat(authServer.sentMethod()).isEqualTo(HttpMethod.POST);
        assertThat(authServer.sentUrl()).hasToString("http://auth-server:9013/sas/tenant-1/oauth2/token");
        assertThat(authServer.sentForm()).containsOnly(
                entry("grant_type", CLIENT_ACCOUNT_GRANT),
                entry("address", ADDRESS),
                entry("password", PASSWORD),
                entry("machine_id", MACHINE_ID));
    }

    @Test
    void signIn_checkedDevice_authenticatesAsTheGatewayClient() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(AUTHORIZATION, GATEWAY_CLIENT_BASIC);
    }

    @Test
    void signIn_callerOnATenantHost_forwardsTheSharedHostNotTheCallersHost() {
        // setup
        stubContributorAdding(X_FORWARDED_HOST, TENANT_HOST);
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(X_FORWARDED_HOST, SHARED_HOST);
    }

    @Test
    void signIn_contributorPassesTheSendersAddress_addressReachesTheAuthServer() {
        // setup
        stubContributorAdding(X_CLIENT_IP, SENDER_ADDRESS);
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(X_CLIENT_IP, SENDER_ADDRESS);
    }

    @ParameterizedTest
    @MethodSource("personRefusals")
    void signIn_authServerRefusesWithAPersonCode_unauthorizedWithThatCode(HttpStatus upstreamStatus, String code) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, "{\"error\":\"" + code + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::hasUntil)
                        .containsExactly(HttpStatus.UNAUTHORIZED, code, false))
                .verify();
    }

    @Test
    void signIn_tooManyAttempts_tooManyRequestsWithTheEndOfTheLock() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST,
                "{\"error\":\"TOO_MANY_ATTEMPTS\",\"error_description\":\"" + LOCK_END + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getUntil)
                        .containsExactly(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", LOCK_END))
                .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"error\":\"TOO_MANY_ATTEMPTS\"}",
            "{\"error\":\"TOO_MANY_ATTEMPTS\",\"error_description\":\"in a while <b>\"}"
    })
    void signIn_tooManyAttemptsWithoutAReadableEnd_tooManyRequestsWithoutAnEnd(String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::hasUntil)
                        .containsExactly(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", false))
                .verify();
    }

    @Test
    void signIn_refusalOfAnotherCodeCarriesADescription_descriptionNotPassedOn() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.UNAUTHORIZED,
                "{\"error\":\"WRONG_CREDENTIALS\",\"error_description\":\"" + LOCK_END + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getCode, PersonAuthRefusedException::hasUntil)
                        .containsExactly("WRONG_CREDENTIALS", false))
                .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not-json",
            "{\"message\":\"WRONG_CREDENTIALS\"}",
            "{\"error\":\"invalid_client\"}",
            "{\"error\":\"invalid_grant\"}",
            "{\"error\":\"unsupported_grant_type\"}",
            "{\"error\":\"Wrong Credentials\"}",
            "{\"error\":\"WRONG_CREDENTIALS<script>\"}"
    })
    void signIn_refusalWithoutAPersonCode_upstreamFailed(String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INTERNAL_SERVER_ERROR", "BAD_GATEWAY", "SERVICE_UNAVAILABLE"})
    void signIn_authServerFails_upstreamFailed(HttpStatus upstreamStatus) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, "{\"error\":\"WRONG_CREDENTIALS\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not-json",
            "{}",
            "{\"access_token\":\"person-token-value\",\"expires_in\":900}",
            "{\"refresh_token\":\"refresh-token-value\",\"expires_in\":900}",
            "{\"access_token\":\"\",\"refresh_token\":\"refresh-token-value\",\"expires_in\":900}",
            "{\"access_token\":\"person-token-value\",\"refresh_token\":\"refresh-token-value\"}"
    })
    void signIn_malformedTokenAnswer_upstreamFailed(String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @Test
    void signIn_authServerUnreachable_upstreamUnreachable() {
        // setup
        StubUpstream authServer = StubUpstream.unreachable();
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE"))
                .verify();
    }

    @Test
    void signIn_refused_logsOnlyTheMspTheDeviceTheStatusAndTheCode() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.UNAUTHORIZED,
                "{\"error\":\"WRONG_CREDENTIALS\",\"error_description\":\"account 42 of pat@customer.example\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signIn = client.signIn(device, credentials, request);

        // verifications
        StepVerifier.create(signIn)
                .expectError(PersonAuthRefusedException.class)
                .verify();
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.INFO, "Auth server refused person sign-in for tenant tenant-1 "
                        + "machine machine-1 (401 UNAUTHORIZED): code=WRONG_CREDENTIALS"));
    }

    @ParameterizedTest
    @MethodSource("answersWithASecret")
    void signIn_anyAnswer_neitherTheRequestNorTheAnswerIsLogged(HttpStatus upstreamStatus, String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).onErrorComplete().block();

        // verifications
        assertThat(authServer.callCount()).isEqualTo(1);
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .allSatisfy(message -> assertThat(message)
                        .doesNotContain(PASSWORD, ADDRESS, PERSON_TOKEN, REFRESH_TOKEN, "upstream-detail", CLIENT_SECRET));
    }

    private PersonTokenClient clientOf(StubUpstream authServer) {
        return new PersonTokenClient(authServer.webClientBuilder(), forwardedHeadersContributor,
                AUTH_SERVER_URL, AUTHORIZE_URL, CLIENT_ID, CLIENT_SECRET);
    }

    private void stubContributorAdding(String name, String value) {
        doAnswer(invocation -> setHeader(invocation, name, value))
                .when(forwardedHeadersContributor).contribute(any(HttpHeaders.class), eq(request));
    }

    private static Object setHeader(InvocationOnMock invocation, String name, String value) {
        HttpHeaders headers = invocation.getArgument(0, HttpHeaders.class);
        headers.set(name, value);
        return null;
    }

    private static Stream<Arguments> personRefusals() {
        return Stream.of(
                Arguments.of(HttpStatus.UNAUTHORIZED, "WRONG_CREDENTIALS"),
                Arguments.of(HttpStatus.BAD_REQUEST, "WRONG_CREDENTIALS"),
                Arguments.of(HttpStatus.UNAUTHORIZED, "INVITE_NOT_ACCEPTED"),
                Arguments.of(HttpStatus.BAD_REQUEST, "CLIENT_ACCESS_SUSPENDED"),
                Arguments.of(HttpStatus.BAD_REQUEST, "DEVICE_NOT_KNOWN"),
                Arguments.of(HttpStatus.BAD_REQUEST, "SIGN_IN_NOT_ENABLED"),
                Arguments.of(HttpStatus.UNAUTHORIZED, "SESSION_ENDED"));
    }

    private static Stream<Arguments> answersWithASecret() {
        return Stream.of(
                Arguments.of(HttpStatus.OK, TOKENS_ANSWER),
                Arguments.of(HttpStatus.OK, "{\"upstream-detail\":\"" + PASSWORD + "\"}"),
                Arguments.of(HttpStatus.UNAUTHORIZED,
                        "{\"error\":\"WRONG_CREDENTIALS\",\"error_description\":\"upstream-detail " + ADDRESS + "\"}"),
                Arguments.of(HttpStatus.BAD_REQUEST, "upstream-detail " + PASSWORD),
                Arguments.of(HttpStatus.BAD_REQUEST, "{\"error\":\"upstream-detail\"}"),
                Arguments.of(HttpStatus.INTERNAL_SERVER_ERROR, "{\"upstream-detail\":\"" + ADDRESS + "\"}"));
    }
}
