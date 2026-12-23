package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.HttpHeaders.ACCEPT;

@ExtendWith(MockitoExtension.class)
class PersonTokenClientCallTest {

    private static final String AUTH_SERVER_URL = "http://auth-server:9013/sas";
    private static final String AUTHORIZE_URL = "https://shared.example.com/sas";
    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String SENT_REFRESH_TOKEN = "sent-refresh-token-value";
    private static final String TOKENS_ANSWER = "{\"access_token\":\"person-token-value\","
            + "\"refresh_token\":\"refresh-token-value\",\"token_type\":\"Bearer\",\"expires_in\":900}";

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
        device = new CheckedDevice("tenant-1", "machine-1");
        credentials = new PersonSignInRequest();
        credentials.setAddress("pat@customer.example");
        credentials.setPassword("correct horse battery staple");
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in").build();
    }

    @AfterEach
    void detachAppender() {
        clientLogger.detachAppender(logAppender);
    }

    @Test
    void signIn_checkedDevice_asksTheAuthServerForJson() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void signOut_checkedDevice_asksTheAuthServerForJson() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signOut(device, SENT_REFRESH_TOKEN, request).block();

        // verifications
        assertThat(authServer.sentHeaders()).containsEntry(ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void signIn_authServerRejectsTheGatewayClient_logsTheOAuthCodeAsAnError() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.UNAUTHORIZED, "{\"error\":\"invalid_client\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).onErrorComplete().block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.ERROR, "Auth server answered person sign-in for tenant tenant-1 "
                        + "machine machine-1 with an unexpected refusal (401 UNAUTHORIZED): code=invalid_client"));
    }

    @Test
    void signIn_refusalWithACodeThatIsNeitherAPersonNorAnOAuthCode_logsNoCode() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, "{\"error\":\"Wrong Credentials\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.signIn(device, credentials, request).onErrorComplete().block();

        // verifications
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.ERROR, "Auth server answered person sign-in for tenant tenant-1 "
                        + "machine machine-1 with an unexpected refusal (400 BAD_REQUEST): code=none"));
    }

    private PersonTokenClient clientOf(StubUpstream authServer) {
        return new PersonTokenClient(authServer.webClientBuilder(), forwardedHeadersContributor,
                AUTH_SERVER_URL, AUTHORIZE_URL, CLIENT_ID, CLIENT_SECRET);
    }
}
