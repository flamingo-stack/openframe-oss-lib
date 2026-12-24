package com.openframe.security.oauth.service.person;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class PersonTokenClientWindowSecondStepTest {

    private static final String PERSON_TOKEN = "person-token-value";
    private static final String ATTEMPT_ID = "Zk3v9QmX1r7TnB5yLw8sHd2cJf6gKp0aUe4iOxVtRqM";
    private static final String CODE = "123456";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new long passphrase";
    private static final String NEEDED = "{\"error\":\"SECOND_STEP_NEEDED\"}";
    private static final String NEEDED_WITH_AN_ATTEMPT =
            "{\"error\":\"SECOND_STEP_NEEDED\",\"attempt_id\":\"" + ATTEMPT_ID + "\"}";
    private static final String SET_UP_NEEDED = "{\"error\":\"SECOND_STEP_SETUP_NEEDED\"}";

    @Mock private ForwardedHeadersContributor forwardedHeadersContributor;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger clientLogger = (Logger) LoggerFactory.getLogger(PersonTokenClient.class);

    private CheckedDevice device;
    private ServerHttpRequest request;

    @BeforeEach
    void setUp() {
        device = new CheckedDevice("tenant-1", "machine-1");
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/password").build();
        logAppender.start();
        clientLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        clientLogger.detachAppender(logAppender);
    }

    @ParameterizedTest
    @EnumSource(value = Call.class, names = {"CHANGE_PASSWORD", "OPEN_CHANGE", "RENEW_RECOVERY_CODES"})
    void windowCall_secondStepNeededWithoutAnAttempt_unauthorizedWithTheCodeAndNoErrorLogged(Call call) {
        // setup
        PersonTokenClient client = clientAnswered(NEEDED);

        // execution
        Mono<?> answered = call.on(client, device, request);

        // verifications
        assertRefused(answered, HttpStatus.UNAUTHORIZED, "SECOND_STEP_NEEDED");
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel)
                .containsExactly(Level.INFO);
    }

    @ParameterizedTest
    @EnumSource(value = Call.class, names = {"CHANGE_PASSWORD", "OPEN_CHANGE", "RENEW_RECOVERY_CODES"})
    void windowCall_secondStepNeededWithAnAttempt_attemptNotPassedOn(Call call) {
        // setup
        PersonTokenClient client = clientAnswered(NEEDED_WITH_AN_ATTEMPT);

        // execution
        Mono<?> answered = call.on(client, device, request);

        // verifications
        assertRefused(answered, HttpStatus.UNAUTHORIZED, "SECOND_STEP_NEEDED");
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void anyCall_setUpNeededWithoutAnAttempt_upstreamFailedAndErrorLogged(Call call) {
        // setup
        PersonTokenClient client = clientAnswered(SET_UP_NEEDED);

        // execution
        Mono<?> answered = call.on(client, device, request);

        // verifications
        assertRefused(answered, HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED");
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel)
                .contains(Level.ERROR);
    }

    @ParameterizedTest
    @EnumSource(value = Call.class, names = {"SIGN_IN_WITH_CODE", "START_SET_UP", "CONFIRM_CHANGE"})
    void callWithAnAttempt_secondStepNeededWithoutAnAttempt_upstreamFailedAndErrorLogged(Call call) {
        // setup
        PersonTokenClient client = clientAnswered(NEEDED);

        // execution
        Mono<?> answered = call.on(client, device, request);

        // verifications
        assertRefused(answered, HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED");
        assertThat(logAppender.list)
                .extracting(ILoggingEvent::getLevel)
                .contains(Level.ERROR);
    }

    private static void assertRefused(Mono<?> answered, HttpStatus status, String code) {
        StepVerifier.create(answered)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getAttemptId)
                        .containsExactly(status, code, null))
                .verify();
    }

    private PersonTokenClient clientAnswered(String refusal) {
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST, refusal);
        return new PersonTokenClient(authServer.webClientBuilder(), forwardedHeadersContributor,
                "http://auth-server:9013/sas", "https://shared.example.com/sas", "openframe-gateway", "secret");
    }

    private enum Call {
        CHANGE_PASSWORD,
        OPEN_CHANGE,
        RENEW_RECOVERY_CODES,
        SIGN_IN_WITH_CODE,
        START_SET_UP,
        CONFIRM_CHANGE;

        private Mono<?> on(PersonTokenClient client, CheckedDevice device, ServerHttpRequest request) {
            return switch (this) {
                case CHANGE_PASSWORD -> client.changePassword(device, passwordChange(), request);
                case OPEN_CHANGE -> client.openChange(device, passwordProof(), request);
                case RENEW_RECOVERY_CODES -> client.renewRecoveryCodes(device, passwordProof(), request);
                case SIGN_IN_WITH_CODE -> client.signInWithCode(device, codeStep(), request);
                case START_SET_UP -> client.startSetUp(device, ATTEMPT_ID, request);
                case CONFIRM_CHANGE -> client.confirmChange(device, confirmation(), request);
            };
        }

        private static PersonPasswordChange passwordChange() {
            return PersonPasswordChange.builder()
                    .personToken(PERSON_TOKEN)
                    .currentPassword(PASSWORD)
                    .newPassword(NEW_PASSWORD)
                    .build();
        }

        private static PersonProof passwordProof() {
            return PersonProof.builder().personToken(PERSON_TOKEN).currentPassword(PASSWORD).build();
        }

        private static PersonCodeStep codeStep() {
            return PersonCodeStep.builder().attemptId(ATTEMPT_ID).code(CODE).build();
        }

        private static PersonCodeConfirmation confirmation() {
            return PersonCodeConfirmation.builder().personToken(PERSON_TOKEN).attemptId(ATTEMPT_ID).code(CODE).build();
        }
    }
}
