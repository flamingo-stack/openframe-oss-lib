package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import static org.springframework.http.HttpHeaders.ACCEPT;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.HOST;

@ExtendWith(MockitoExtension.class)
class PersonTokenClientPasswordTest {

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
    private static final String PERSON_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzaWQiOiJzZXNzaW9uLTEifQ.cGVyc29u";
    private static final String CURRENT_PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new long passphrase";
    private static final String LOCK_END = "2026-12-23T20:15:00Z";
    private static final String X_FORWARDED_HOST = "X-Forwarded-Host";
    private static final String X_CLIENT_IP = "X-Client-Ip";
    private static final String SENDER_ADDRESS = "203.0.113.7";

    @Mock
    private ForwardedHeadersContributor forwardedHeadersContributor;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger clientLogger = (Logger) LoggerFactory.getLogger(PersonTokenClient.class);
    private CheckedDevice device;
    private PersonPasswordChange change;
    private ServerHttpRequest request;

    @BeforeEach
    void setUp() {
        logAppender.start();
        clientLogger.addAppender(logAppender);
        device = new CheckedDevice(TENANT_ID, MACHINE_ID);
        change = PersonPasswordChange.builder()
                .personToken(PERSON_TOKEN)
                .currentPassword(CURRENT_PASSWORD)
                .newPassword(NEW_PASSWORD)
                .build();
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/password")
                .header(HOST, TENANT_HOST)
                .build();
    }

    @AfterEach
    void detachAppender() {
        clientLogger.detachAppender(logAppender);
    }

    @Test
    void changePassword_authServerAnswersNoContent_completes() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<Void> changed = client.changePassword(device, change, request);

        // verifications
        StepVerifier.create(changed).verifyComplete();
        assertThat(authServer.callCount()).isEqualTo(1);
    }

    @Test
    void changePassword_checkedDevice_postsThePersonTokenTheDeviceAndBothPasswordsToTheMspsPasswordEndpoint() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).block();

        // verifications
        assertThat(authServer.sentMethod()).isEqualTo(HttpMethod.POST);
        assertThat(authServer.sentUrl()).hasToString("http://auth-server:9013/sas/tenant-1/oauth2/person/password");
        assertThat(authServer.sentForm()).containsOnly(
                entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID),
                entry("current_password", CURRENT_PASSWORD),
                entry("new_password", NEW_PASSWORD));
    }

    @Test
    void changePassword_bodyHadNoPasswords_sendsThemEmptyForTheAuthServerToRefuse() {
        // setup
        PersonPasswordChange changeWithoutPasswords = PersonPasswordChange.builder().personToken(PERSON_TOKEN).build();
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, "{\"error\":\"PASSWORD_BLANK\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, changeWithoutPasswords, request).onErrorComplete().block();

        // verifications
        assertThat(authServer.sentForm()).containsOnly(
                entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID),
                entry("current_password", ""),
                entry("new_password", ""));
    }

    @Test
    void changePassword_checkedDevice_authenticatesAsTheGatewayClientAndAsksForJson() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).block();

        // verifications
        assertThat(authServer.sentHeaders())
                .containsEntry(AUTHORIZATION, GATEWAY_CLIENT_BASIC)
                .containsEntry(ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void changePassword_callerOnATenantHost_forwardsTheSharedHostAndTheSendersAddress() {
        // setup
        doAnswer(PersonTokenClientPasswordTest::addCallerHeaders)
                .when(forwardedHeadersContributor).contribute(any(HttpHeaders.class), eq(request));
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).block();

        // verifications
        assertThat(authServer.sentHeaders())
                .containsEntry(X_FORWARDED_HOST, SHARED_HOST)
                .containsEntry(X_CLIENT_IP, SENDER_ADDRESS);
    }

    @ParameterizedTest
    @MethodSource("refusalsOfTheAuthServer")
    void changePassword_authServerRefuses_statusOfTheContractWithTheAuthServersCode(HttpStatus upstreamStatus, String code,
                                                                                    HttpStatus expectedStatus) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, "{\"error\":\"" + code + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<Void> changed = client.changePassword(device, change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getUntil)
                        .containsExactly(expectedStatus, code, null))
                .verify();
    }

    @Test
    void changePassword_tooManyAttempts_tooManyRequestsWithTheEndOfTheLock() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST,
                "{\"error\":\"TOO_MANY_ATTEMPTS\",\"error_description\":\"" + LOCK_END + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<Void> changed = client.changePassword(device, change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getUntil)
                        .containsExactly(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", LOCK_END))
                .verify();
    }

    @ParameterizedTest
    @MethodSource("answersTheGatewayCannotUse")
    void changePassword_authServerFailsOrAnswersUnreadably_upstreamFailed(HttpStatus upstreamStatus, String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<Void> changed = client.changePassword(device, change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @Test
    void changePassword_authServerUnreachable_upstreamUnreachable() {
        // setup
        StubUpstream authServer = StubUpstream.unreachable();
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<Void> changed = client.changePassword(device, change, request);

        // verifications
        StepVerifier.create(changed)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE"))
                .verify();
    }

    @Test
    void changePassword_refused_logsOnlyTheMspTheDeviceTheStatusAndTheCode() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST,
                "{\"error\":\"PASSWORD_TOO_SHORT\",\"error_description\":\"at least 15 characters\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).onErrorComplete().block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.INFO, "Auth server refused person password change for tenant tenant-1 "
                        + "machine machine-1 (400 BAD_REQUEST): code=PASSWORD_TOO_SHORT"));
    }

    @ParameterizedTest
    @MethodSource("answersWithASecret")
    void changePassword_anyAnswer_neitherThePasswordsNorThePersonTokenNorTheAnswerIsLogged(HttpStatus upstreamStatus,
                                                                                           String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).onErrorComplete().block();

        // verifications
        assertThat(authServer.callCount()).isEqualTo(1);
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .allSatisfy(message -> assertThat(message)
                        .doesNotContain(CURRENT_PASSWORD, NEW_PASSWORD, PERSON_TOKEN, "upstream-detail", CLIENT_SECRET));
    }

    private PersonTokenClient clientOf(StubUpstream authServer) {
        return new PersonTokenClient(authServer.webClientBuilder(), forwardedHeadersContributor,
                AUTH_SERVER_URL, AUTHORIZE_URL, CLIENT_ID, CLIENT_SECRET);
    }

    private static Object addCallerHeaders(InvocationOnMock invocation) {
        HttpHeaders headers = invocation.getArgument(0, HttpHeaders.class);
        headers.set(X_FORWARDED_HOST, TENANT_HOST);
        headers.set(X_CLIENT_IP, SENDER_ADDRESS);
        return null;
    }

    private static Stream<Arguments> refusalsOfTheAuthServer() {
        return Stream.of(
                Arguments.of(HttpStatus.UNAUTHORIZED, "SESSION_ENDED", HttpStatus.UNAUTHORIZED),
                Arguments.of(HttpStatus.BAD_REQUEST, "WRONG_CREDENTIALS", HttpStatus.UNAUTHORIZED),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_SHORT", HttpStatus.BAD_REQUEST),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG", HttpStatus.BAD_REQUEST),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_COMMON", HttpStatus.BAD_REQUEST),
                Arguments.of(HttpStatus.BAD_REQUEST, "PASSWORD_BLANK", HttpStatus.BAD_REQUEST));
    }

    private static Stream<Arguments> answersTheGatewayCannotUse() {
        return Stream.of(
                Arguments.of(HttpStatus.INTERNAL_SERVER_ERROR, "{\"error\":\"server_error\"}"),
                Arguments.of(HttpStatus.BAD_GATEWAY, ""),
                Arguments.of(HttpStatus.BAD_REQUEST, ""),
                Arguments.of(HttpStatus.BAD_REQUEST, "not-json"),
                Arguments.of(HttpStatus.UNAUTHORIZED, "{\"error\":\"invalid_client\"}"),
                Arguments.of(HttpStatus.BAD_REQUEST, "{\"error\":\"password_too_short\"}"));
    }

    private static Stream<Arguments> answersWithASecret() {
        return Stream.of(
                Arguments.of(HttpStatus.NO_CONTENT, ""),
                Arguments.of(HttpStatus.BAD_REQUEST,
                        "{\"error\":\"WRONG_CREDENTIALS\",\"error_description\":\"upstream-detail " + CURRENT_PASSWORD + "\"}"),
                Arguments.of(HttpStatus.BAD_REQUEST, "upstream-detail " + NEW_PASSWORD),
                Arguments.of(HttpStatus.UNAUTHORIZED, "{\"upstream-detail\":\"" + PERSON_TOKEN + "\"}"),
                Arguments.of(HttpStatus.INTERNAL_SERVER_ERROR, "{\"upstream-detail\":\"" + NEW_PASSWORD + "\"}"));
    }
}
