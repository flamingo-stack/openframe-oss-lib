package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
class PersonTokenClientRefreshTest {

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
    private static final String CLIENT_ACCOUNT_REFRESH_GRANT = "urn:openframe:params:oauth:grant-type:client-account-refresh";
    private static final String SENT_REFRESH_TOKEN = "sent-refresh-token-value";
    private static final String PERSON_TOKEN = "person-token-value";
    private static final String NEW_REFRESH_TOKEN = "new-refresh-token-value";
    private static final String TOKENS_ANSWER = "{\"access_token\":\"person-token-value\","
            + "\"refresh_token\":\"new-refresh-token-value\",\"token_type\":\"Bearer\",\"expires_in\":900}";
    private static final String X_FORWARDED_HOST = "X-Forwarded-Host";
    private static final String X_CLIENT_IP = "X-Client-Ip";
    private static final String SENDER_ADDRESS = "203.0.113.7";

    @Mock
    private ForwardedHeadersContributor forwardedHeadersContributor;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger clientLogger = (Logger) LoggerFactory.getLogger(PersonTokenClient.class);
    private CheckedDevice device;
    private ServerHttpRequest request;

    @BeforeEach
    void setUp() {
        logAppender.start();
        clientLogger.addAppender(logAppender);
        device = new CheckedDevice(TENANT_ID, MACHINE_ID);
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/refresh")
                .header(HOST, TENANT_HOST)
                .build();
    }

    @AfterEach
    void detachAppender() {
        clientLogger.detachAppender(logAppender);
    }

    @Test
    void refresh_authServerAnswersTokens_personTokensWithTheReplacedRefreshToken() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectNext(new PersonTokens(PERSON_TOKEN, NEW_REFRESH_TOKEN, 900))
                .verifyComplete();
    }

    @Test
    void refresh_checkedDevice_redeemsTheClientAccountRefreshGrantAtTheMspsTokenEndpoint() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.refresh(device, SENT_REFRESH_TOKEN, request).block();

        // verifications
        assertThat(authServer.sentMethod()).isEqualTo(HttpMethod.POST);
        assertThat(authServer.sentUrl()).hasToString("http://auth-server:9013/sas/tenant-1/oauth2/token");
        assertThat(authServer.sentForm()).containsOnly(
                entry("grant_type", CLIENT_ACCOUNT_REFRESH_GRANT),
                entry("refresh_token", SENT_REFRESH_TOKEN),
                entry("machine_id", MACHINE_ID));
    }

    @Test
    void refresh_checkedDevice_authenticatesAsTheGatewayClient() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.refresh(device, SENT_REFRESH_TOKEN, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(AUTHORIZATION, GATEWAY_CLIENT_BASIC);
    }

    @Test
    void refresh_callerOnATenantHost_forwardsTheSharedHostNotTheCallersHost() {
        // setup
        stubContributorAdding(X_FORWARDED_HOST, TENANT_HOST);
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.refresh(device, SENT_REFRESH_TOKEN, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(X_FORWARDED_HOST, SHARED_HOST);
    }

    @Test
    void refresh_contributorPassesTheSendersAddress_addressReachesTheAuthServer() {
        // setup
        stubContributorAdding(X_CLIENT_IP, SENDER_ADDRESS);
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.refresh(device, SENT_REFRESH_TOKEN, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(X_CLIENT_IP, SENDER_ADDRESS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNAUTHORIZED", "BAD_REQUEST"})
    void refresh_sessionEnded_unauthorizedWithSessionEnded(HttpStatus upstreamStatus) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, "{\"error\":\"SESSION_ENDED\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::hasUntil)
                        .containsExactly(HttpStatus.UNAUTHORIZED, "SESSION_ENDED", false))
                .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-json", "{\"error\":\"invalid_grant\"}", "{\"error\":\"invalid_client\"}"})
    void refresh_refusalWithoutAPersonCode_upstreamFailed(String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @Test
    void refresh_authServerFails_upstreamFailed() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.INTERNAL_SERVER_ERROR, "{\"error\":\"SESSION_ENDED\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @Test
    void refresh_malformedTokenAnswer_upstreamFailed() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, "{\"access_token\":\"person-token-value\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED"))
                .verify();
    }

    @Test
    void refresh_authServerUnreachable_upstreamUnreachable() {
        // setup
        StubUpstream authServer = StubUpstream.unreachable();
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode)
                        .containsExactly(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE"))
                .verify();
    }

    @Test
    void refresh_refused_logsOnlyTheMspTheDeviceTheStatusAndTheCode() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.UNAUTHORIZED,
                "{\"error\":\"SESSION_ENDED\",\"error_description\":\"session 42\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> refresh = client.refresh(device, SENT_REFRESH_TOKEN, request);

        // verifications
        StepVerifier.create(refresh)
                .expectError(PersonAuthRefusedException.class)
                .verify();
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.INFO, "Auth server refused person refresh for tenant tenant-1 "
                        + "machine machine-1 (401 UNAUTHORIZED): code=SESSION_ENDED"));
    }

    @ParameterizedTest
    @MethodSource("answersWithASecret")
    void refresh_anyAnswer_neitherTheRefreshTokensNorTheAnswerIsLogged(HttpStatus upstreamStatus, String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(upstreamStatus, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.refresh(device, SENT_REFRESH_TOKEN, request).onErrorComplete().block();

        // verifications
        assertThat(authServer.callCount()).isEqualTo(1);
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .allSatisfy(message -> assertThat(message)
                        .doesNotContain(SENT_REFRESH_TOKEN, PERSON_TOKEN, NEW_REFRESH_TOKEN, "upstream-detail", CLIENT_SECRET));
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

    private static Stream<Arguments> answersWithASecret() {
        return Stream.of(
                Arguments.of(HttpStatus.OK, TOKENS_ANSWER),
                Arguments.of(HttpStatus.UNAUTHORIZED,
                        "{\"error\":\"SESSION_ENDED\",\"error_description\":\"upstream-detail " + SENT_REFRESH_TOKEN + "\"}"),
                Arguments.of(HttpStatus.BAD_REQUEST, "upstream-detail " + SENT_REFRESH_TOKEN),
                Arguments.of(HttpStatus.INTERNAL_SERVER_ERROR, "{\"upstream-detail\":\"" + SENT_REFRESH_TOKEN + "\"}"));
    }
}
