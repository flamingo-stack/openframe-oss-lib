package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

@ExtendWith(MockitoExtension.class)
class PersonTokenClientSecondStepTest {

    private static final String PERSON_ENDPOINTS = "http://auth-server:9013/sas/tenant-1/oauth2/person";
    private static final String TOKEN_ENDPOINT = "http://auth-server:9013/sas/tenant-1/oauth2/token";
    private static final String CLIENT_ACCOUNT_GRANT = "urn:openframe:params:oauth:grant-type:client-account";
    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_TOKEN = "person-token-value";
    private static final String ATTEMPT_ID = "Zk3v9QmX1r7TnB5yLw8sHd2cJf6gKp0aUe4iOxVtRqM";
    private static final String CODE = "123456";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String NEW_PASSWORD = "a brand new long passphrase";
    private static final String TOKENS_ANSWER = "{\"access_token\":\"new-person-token\",\"refresh_token\":\"new-refresh-token\","
            + "\"token_type\":\"Bearer\",\"expires_in\":3600";
    private static final String CODES_ANSWER = "{\"recovery_codes\":[\"AAAA-BBBB-CCCC-DDDD\",\"EEEE-FFFF-GGGG-HHHH\"]}";
    private static final List<String> CODES = List.of("AAAA-BBBB-CCCC-DDDD", "EEEE-FFFF-GGGG-HHHH");
    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String OTPAUTH_URI = "otpauth://totp/Acme:pat?secret=JBSWY3DPEHPK3PXP";

    @Mock private ForwardedHeadersContributor forwardedHeadersContributor;

    private CheckedDevice device;
    private ServerHttpRequest request;
    private PersonCodeStep step;
    private PersonProof codeProof;
    private PersonCodeConfirmation confirmation;

    @BeforeEach
    void setUp() {
        device = new CheckedDevice("tenant-1", MACHINE_ID);
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in").build();
        step = PersonCodeStep.builder().attemptId(ATTEMPT_ID).code(CODE).build();
        codeProof = PersonProof.builder().personToken(PERSON_TOKEN).code(CODE).build();
        confirmation = PersonCodeConfirmation.builder().personToken(PERSON_TOKEN).attemptId(ATTEMPT_ID).code(CODE).build();
    }

    @Test
    void signInWithCode_attemptAndCode_redeemedWithTheSignInGrantWithoutAddressOrPassword() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER + "}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonTokens tokens = client.signInWithCode(device, step, request).block();

        // verifications
        assertThat(tokens).isEqualTo(new PersonTokens("new-person-token", "new-refresh-token", 3600));
        assertThat(authServer.sentUrl()).hasToString(TOKEN_ENDPOINT);
        assertThat(authServer.sentForm()).containsOnly(
                entry("grant_type", CLIENT_ACCOUNT_GRANT),
                entry("attempt_id", ATTEMPT_ID),
                entry("code", CODE),
                entry("machine_id", MACHINE_ID));
    }

    @Test
    void signInWithCode_firstCodeOfANewApp_recoveryCodesBesideTheTokens() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, TOKENS_ANSWER
                + ",\"recovery_codes\":[\"AAAA-BBBB-CCCC-DDDD\",\"EEEE-FFFF-GGGG-HHHH\"]}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonTokens tokens = client.signInWithCode(device, step, request).block();

        // verifications
        assertThat(tokens).isEqualTo(new PersonTokens("new-person-token", "new-refresh-token", 3600, CODES));
    }

    @Test
    void startSetUp_attempt_postedToTheSignInsSecondStepAndSecretAndUriRead() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, setUpAnswer(""));
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonAuthenticatorSetUp setUp = client.startSetUp(device, ATTEMPT_ID, request).block();

        // verifications
        assertThat(setUp).isEqualTo(new PersonAuthenticatorSetUp(null, SECRET, OTPAUTH_URI));
        assertThat(authServer.sentUrl()).hasToString(PERSON_ENDPOINTS + "/sign-in/second-step");
        assertThat(authServer.sentForm()).containsOnly(entry("attempt_id", ATTEMPT_ID), entry("machine_id", MACHINE_ID));
    }

    @Test
    void openChange_code_postedWithThePersonTokenAndNoPasswordAndAttemptRead() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, setUpAnswer("\"attempt_id\":\"" + ATTEMPT_ID + "\","));
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonAuthenticatorSetUp setUp = client.openChange(device, codeProof, request).block();

        // verifications
        assertThat(setUp).isEqualTo(new PersonAuthenticatorSetUp(ATTEMPT_ID, SECRET, OTPAUTH_URI));
        assertThat(authServer.sentUrl()).hasToString(PERSON_ENDPOINTS + "/second-step");
        assertThat(authServer.sentForm()).containsOnly(entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID), entry("code", CODE));
    }

    @Test
    void openChange_password_postedWithThePersonTokenAndNoCode() {
        // setup
        PersonProof passwordProof = PersonProof.builder().personToken(PERSON_TOKEN).currentPassword(PASSWORD).build();
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, setUpAnswer("\"attempt_id\":\"" + ATTEMPT_ID + "\","));
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.openChange(device, passwordProof, request).block();

        // verifications
        assertThat(authServer.sentForm()).containsOnly(entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID), entry("current_password", PASSWORD));
    }

    @Test
    void confirmChange_attemptAndCode_postedWithThePersonTokenAndRecoveryCodesRead() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, CODES_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonRecoveryCodes codes = client.confirmChange(device, confirmation, request).block();

        // verifications
        assertThat(codes).isEqualTo(new PersonRecoveryCodes(CODES));
        assertThat(authServer.sentUrl()).hasToString(PERSON_ENDPOINTS + "/second-step/confirm");
        assertThat(authServer.sentForm()).containsOnly(entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID), entry("attempt_id", ATTEMPT_ID), entry("code", CODE));
    }

    @Test
    void renewRecoveryCodes_code_postedWithThePersonTokenAndRecoveryCodesRead() {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, CODES_ANSWER);
        PersonTokenClient client = clientOf(authServer);

        // execution
        PersonRecoveryCodes codes = client.renewRecoveryCodes(device, codeProof, request).block();

        // verifications
        assertThat(codes).isEqualTo(new PersonRecoveryCodes(CODES));
        assertThat(authServer.sentUrl()).hasToString(PERSON_ENDPOINTS + "/recovery-codes");
        assertThat(authServer.sentForm()).containsOnly(entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID), entry("code", CODE));
    }

    @Test
    void changePassword_codeInsteadOfTheCurrentPassword_codeSentAndNoCurrentPassword() {
        // setup
        PersonPasswordChange change = PersonPasswordChange.builder()
                .personToken(PERSON_TOKEN).code(CODE).newPassword(NEW_PASSWORD).build();
        StubUpstream authServer = StubUpstream.answering(HttpStatus.NO_CONTENT);
        PersonTokenClient client = clientOf(authServer);

        // execution
        client.changePassword(device, change, request).block();

        // verifications
        assertThat(authServer.sentForm()).containsOnly(entry("person_token", PERSON_TOKEN),
                entry("machine_id", MACHINE_ID), entry("code", CODE), entry("new_password", NEW_PASSWORD));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SECOND_STEP_NEEDED", "SECOND_STEP_SETUP_NEEDED"})
    void signIn_authServerNeedsASecondStep_unauthorizedWithTheAttempt(String code) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST,
                "{\"error\":\"" + code + "\",\"attempt_id\":\"" + ATTEMPT_ID + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signedIn = client.signIn(device, credentials(), request);

        // verifications
        assertRefused(signedIn, HttpStatus.UNAUTHORIZED, code, ATTEMPT_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"attempt_id\":\"\"", ",\"attempt_id\":5", ",\"attempt_id\":\"has a space\"",
            ",\"attempt_id\":null"})
    void signIn_secondStepNeededWithoutAUsableAttempt_upstreamFailed(String attemptField) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.BAD_REQUEST,
                "{\"error\":\"SECOND_STEP_NEEDED\"" + attemptField + "}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signedIn = client.signIn(device, credentials(), request);

        // verifications
        assertRefused(signedIn, HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WRONG_CODE", "ATTEMPT_EXPIRED", "SECOND_STEP_NOT_AVAILABLE", "SECOND_STEP_NOT_SET_UP",
            "SESSION_ENDED", "CLIENT_ACCESS_SUSPENDED"})
    void signInWithCode_refusedWithAnotherCode_unauthorizedAndAnAttemptInTheAnswerNotPassedOn(String code) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.UNAUTHORIZED,
                "{\"error\":\"" + code + "\",\"attempt_id\":\"" + ATTEMPT_ID + "\"}");
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<PersonTokens> signedIn = client.signInWithCode(device, step, request);

        // verifications
        assertRefused(signedIn, HttpStatus.UNAUTHORIZED, code, null);
    }

    @ParameterizedTest
    @MethodSource("answersThatMissSomething")
    void anyCall_answerWithoutWhatItMustHold_upstreamFailed(Call call, String answer) {
        // setup
        StubUpstream authServer = StubUpstream.answering(HttpStatus.OK, answer);
        PersonTokenClient client = clientOf(authServer);

        // execution
        Mono<?> answered = call.on(client, this);

        // verifications
        assertRefused(answered, HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED", null);
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void anyCall_authServerUnreachable_upstreamUnreachable(Call call) {
        // setup
        PersonTokenClient client = clientOf(StubUpstream.unreachable());

        // execution
        Mono<?> answered = call.on(client, this);

        // verifications
        assertRefused(answered, HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNREACHABLE", null);
    }

    @ParameterizedTest
    @CsvSource({"SIGN_IN_WITH_CODE", "START_SET_UP", "OPEN_CHANGE", "CONFIRM_CHANGE", "RENEW_RECOVERY_CODES"})
    void anyCall_authServerFails_upstreamFailed(Call call) {
        // setup
        PersonTokenClient client =
                clientOf(StubUpstream.answering(HttpStatus.INTERNAL_SERVER_ERROR, "{\"error\":\"server_error\"}"));

        // execution
        Mono<?> answered = call.on(client, this);

        // verifications
        assertRefused(answered, HttpStatus.BAD_GATEWAY, "UPSTREAM_FAILED", null);
    }

    private static void assertRefused(Mono<?> answered, HttpStatus status, String code, String attemptId) {
        StepVerifier.create(answered)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getAttemptId)
                        .containsExactly(status, code, attemptId))
                .verify();
    }

    private static Stream<Arguments> answersThatMissSomething() {
        return Stream.of(
                Arguments.of(Call.SIGN_IN_WITH_CODE, "{\"recovery_codes\":[\"AAAA-BBBB-CCCC-DDDD\"]}"),
                Arguments.of(Call.START_SET_UP, "{\"secret\":\"JBSWY3DPEHPK3PXP\"}"),
                Arguments.of(Call.START_SET_UP, "{\"otpauth_uri\":\"otpauth://x\"}"),
                Arguments.of(Call.START_SET_UP, "not-json"),
                Arguments.of(Call.START_SET_UP, ""),
                Arguments.of(Call.OPEN_CHANGE, "{\"secret\":\"JBSWY3DPEHPK3PXP\",\"otpauth_uri\":\"otpauth://x\"}"),
                Arguments.of(Call.CONFIRM_CHANGE, "{}"),
                Arguments.of(Call.CONFIRM_CHANGE, "{\"recovery_codes\":[]}"),
                Arguments.of(Call.RENEW_RECOVERY_CODES, "{\"recovery_codes\":null}"),
                Arguments.of(Call.RENEW_RECOVERY_CODES, "{\"recovery_codes\":\"AAAA-BBBB-CCCC-DDDD\"}"));
    }

    private static String setUpAnswer(String attemptField) {
        return "{" + attemptField + "\"secret\":\"" + SECRET + "\",\"otpauth_uri\":\"" + OTPAUTH_URI + "\"}";
    }

    private static PersonSignInRequest credentials() {
        PersonSignInRequest credentials = new PersonSignInRequest();
        credentials.setAddress("pat@customer.example");
        credentials.setPassword(PASSWORD);
        return credentials;
    }

    private PersonTokenClient clientOf(StubUpstream authServer) {
        return new PersonTokenClient(authServer.webClientBuilder(), forwardedHeadersContributor,
                "http://auth-server:9013/sas", "https://shared.example.com/sas", "openframe-gateway", "secret");
    }

    private enum Call {
        SIGN_IN_WITH_CODE,
        START_SET_UP,
        OPEN_CHANGE,
        CONFIRM_CHANGE,
        RENEW_RECOVERY_CODES;

        private Mono<?> on(PersonTokenClient client, PersonTokenClientSecondStepTest test) {
            return switch (this) {
                case SIGN_IN_WITH_CODE -> client.signInWithCode(test.device, test.step, test.request);
                case START_SET_UP -> client.startSetUp(test.device, ATTEMPT_ID, test.request);
                case OPEN_CHANGE -> client.openChange(test.device, test.codeProof, test.request);
                case CONFIRM_CHANGE -> client.confirmChange(test.device, test.confirmation, test.request);
                case RENEW_RECOVERY_CODES -> client.renewRecoveryCodes(test.device, test.codeProof, test.request);
            };
        }
    }
}
