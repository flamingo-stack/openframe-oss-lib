package com.openframe.security.oauth.controller.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import com.openframe.security.oauth.service.person.CheckedDevice;
import com.openframe.security.oauth.service.person.DeviceTokenCheck;
import com.openframe.security.oauth.service.person.PersonAuthService;
import com.openframe.security.oauth.service.person.PersonTokenClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;

@ExtendWith(MockitoExtension.class)
class PersonSecondStepNeverLoggedTest {

    private static final String ATTEMPT_ID = "Zk3v9QmX1r7TnB5yLw8sHd2cJf6gKp0aUe4iOxVtRqM";
    private static final String CODE = "804213";
    private static final String RECOVERY_CODE = "7K2M-9QXT-4HVB-W3ZN";
    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String OTPAUTH_URI = "otpauth://totp/Acme:pat?secret=JBSWY3DPEHPK3PXP";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String PERSON_TOKEN = "sent-person-token";
    private static final String NEW_PERSON_TOKEN = "new-person-token";
    private static final String NEW_REFRESH_TOKEN = "new-refresh-token";
    private static final List<String> SECRETS = List.of(ATTEMPT_ID, CODE, RECOVERY_CODE, SECRET, "otpauth", PASSWORD,
            PERSON_TOKEN, NEW_PERSON_TOKEN, NEW_REFRESH_TOKEN, "sent-refresh-token");
    private static final String CODE_STEP = "{\"attemptId\":\"" + ATTEMPT_ID + "\",\"code\":\"" + CODE + "\"}";
    private static final String TOKENS = "{\"access_token\":\"" + NEW_PERSON_TOKEN + "\",\"refresh_token\":\""
            + NEW_REFRESH_TOKEN + "\",\"expires_in\":3600,\"recovery_codes\":[\"" + RECOVERY_CODE + "\"]}";
    private static final String SET_UP = "{\"attempt_id\":\"" + ATTEMPT_ID + "\",\"secret\":\"" + SECRET
            + "\",\"otpauth_uri\":\"" + OTPAUTH_URI + "\"}";
    private static final String CODES = "{\"recovery_codes\":[\"" + RECOVERY_CODE + "\"]}";

    @Mock private DeviceTokenCheck deviceTokenCheck;
    @Mock private ForwardedHeadersContributor forwardedHeadersContributor;

    private final Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final Logger springLogger = (Logger) LoggerFactory.getLogger("org.springframework");
    private final Logger openframeLogger = (Logger) LoggerFactory.getLogger("com.openframe");
    private ListAppender<ILoggingEvent> logs;
    private Level rootLevel;
    private Level springLevel;
    private Level openframeLevel;

    @BeforeEach
    void setUp() {
        rootLevel = rootLogger.getLevel();
        springLevel = springLogger.getLevel();
        openframeLevel = openframeLogger.getLevel();
        logs = new ListAppender<>();
        logs.start();
        rootLogger.addAppender(logs);
        rootLogger.setLevel(Level.TRACE);
        springLogger.setLevel(Level.TRACE);
        openframeLogger.setLevel(Level.TRACE);
    }

    @AfterEach
    void tearDown() {
        rootLogger.detachAppender(logs);
        rootLogger.setLevel(rootLevel);
        springLogger.setLevel(springLevel);
        openframeLogger.setLevel(openframeLevel);
    }

    @ParameterizedTest
    @MethodSource("calls")
    void anyRoute_everyLoggerAtTrace_noSecretInAnyLineOrStackTrace(String route, String body, HttpStatus upstreamStatus,
                                                                   String upstreamAnswer, HttpStatus expected) {
        // setup
        CheckedDevice device = new CheckedDevice("tenant-1", "machine-1");
        lenient().when(deviceTokenCheck.check(any(ServerHttpRequest.class))).thenReturn(Mono.just(device));
        WebTestClient webTestClient = clientInFrontOf(upstreamStatus, upstreamAnswer);

        // execution
        WebTestClient.ResponseSpec response = webTestClient.post().uri("/person-auth" + route)
                .header("X-Person-Token", PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body.getBytes())
                .exchange();

        // verifications
        response.expectStatus().isEqualTo(expected);
        List<String> lines = List.copyOf(logs.list).stream()
                .filter(PersonSecondStepNeverLoggedTest::isOfTheGateway)
                .map(PersonSecondStepNeverLoggedTest::textOf)
                .toList();
        List<String> linesWithASecret = lines.stream()
                .filter(line -> SECRETS.stream().anyMatch(line::contains))
                .toList();
        assertThat(lines).isNotEmpty();
        assertThat(linesWithASecret).isEmpty();
    }

    private WebTestClient clientInFrontOf(HttpStatus upstreamStatus, String upstreamAnswer) {
        WebClient.Builder authServer = WebClient.builder().exchangeFunction(sent -> Mono.just(
                ClientResponse.create(upstreamStatus)
                        .header(CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(upstreamAnswer)
                        .build()));
        PersonTokenClient personTokenClient = new PersonTokenClient(authServer, forwardedHeadersContributor,
                "http://auth-server:9013/sas", "https://shared.example.com/sas", "openframe-gateway", "secret");
        PersonAuthService service = new PersonAuthService(deviceTokenCheck, personTokenClient);
        return WebTestClient.bindToController(new PersonAuthController(service))
                .controllerAdvice(new PersonAuthExceptionHandler())
                .build();
    }

    private static boolean isOfTheGateway(ILoggingEvent event) {
        return !event.getLoggerName().startsWith("org.springframework.test");
    }

    private static String textOf(ILoggingEvent event) {
        IThrowableProxy thrown = event.getThrowableProxy();
        String trace = thrown == null ? "" : ThrowableProxyUtil.asString(thrown);
        return event.getLevel() + " " + event.getLoggerName() + " " + event.getFormattedMessage() + trace;
    }

    private static Stream<Arguments> calls() {
        String credentials = "{\"address\":\"pat@customer.example\",\"password\":\"" + PASSWORD + "\"}";
        String attempt = "{\"attemptId\":\"" + ATTEMPT_ID + "\"}";
        String code = "{\"code\":\"" + CODE + "\"}";
        String recoveryCode = "{\"code\":\"" + RECOVERY_CODE + "\"}";
        String needed = "{\"error\":\"SECOND_STEP_NEEDED\",\"attempt_id\":\"" + ATTEMPT_ID + "\"}";
        String wrongCode = "{\"error\":\"WRONG_CODE\",\"attempt_id\":\"" + ATTEMPT_ID + "\"}";
        return Stream.of(
                Arguments.of("/sign-in", credentials, HttpStatus.OK, TOKENS, HttpStatus.OK),
                Arguments.of("/refresh", "{\"refreshToken\":\"sent-refresh-token\"}", HttpStatus.OK, TOKENS, HttpStatus.OK),
                Arguments.of("/sign-in", credentials, HttpStatus.BAD_REQUEST, needed, HttpStatus.UNAUTHORIZED),
                Arguments.of("/sign-in", CODE_STEP, HttpStatus.OK, TOKENS, HttpStatus.OK),
                Arguments.of("/sign-in", CODE_STEP, HttpStatus.BAD_REQUEST, wrongCode, HttpStatus.UNAUTHORIZED),
                Arguments.of("/sign-in", CODE_STEP, HttpStatus.OK, "[\"" + RECOVERY_CODE + "\"]", HttpStatus.BAD_GATEWAY),
                Arguments.of("/sign-in", "{\"attemptId\":\"" + ATTEMPT_ID + "\",\"code\":\"\"}", HttpStatus.OK, TOKENS,
                        HttpStatus.BAD_REQUEST),
                Arguments.of("/sign-in/confirm", CODE_STEP, HttpStatus.OK, TOKENS, HttpStatus.OK),
                Arguments.of("/sign-in/second-step", attempt, HttpStatus.OK, SET_UP, HttpStatus.OK),
                Arguments.of("/sign-in/second-step", attempt, HttpStatus.OK, "{\"secret\":[\"" + SECRET + "\"]}",
                        HttpStatus.BAD_GATEWAY),
                Arguments.of("/second-step", recoveryCode, HttpStatus.OK, SET_UP, HttpStatus.OK),
                Arguments.of("/second-step/confirm", CODE_STEP, HttpStatus.OK, CODES, HttpStatus.OK),
                Arguments.of("/recovery-codes", code, HttpStatus.OK, CODES, HttpStatus.OK),
                Arguments.of("/recovery-codes", code, HttpStatus.INTERNAL_SERVER_ERROR, wrongCode, HttpStatus.BAD_GATEWAY));
    }
}
