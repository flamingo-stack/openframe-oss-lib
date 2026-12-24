package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.service.person.PersonAuthService;
import com.openframe.security.oauth.service.person.PersonCodeConfirmation;
import com.openframe.security.oauth.service.person.PersonCodeStep;
import com.openframe.security.oauth.service.person.PersonPasswordChange;
import com.openframe.security.oauth.service.person.PersonProof;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.HttpHeaders.SET_COOKIE;

@ExtendWith(MockitoExtension.class)
class PersonAuthControllerSecondStepTest {

    private static final String SIGN_IN = "/person-auth/sign-in";
    private static final String SIGN_IN_SECOND_STEP = "/person-auth/sign-in/second-step";
    private static final String SIGN_IN_CONFIRM = "/person-auth/sign-in/confirm";
    private static final String SECOND_STEP = "/person-auth/second-step";
    private static final String SECOND_STEP_CONFIRM = "/person-auth/second-step/confirm";
    private static final String RECOVERY_CODES = "/person-auth/recovery-codes";
    private static final String PASSWORD = "/person-auth/password";
    private static final String X_PERSON_TOKEN = "X-Person-Token";
    private static final String PERSON_TOKEN = "person-token-value";
    private static final String ATTEMPT_ID = "Zk3v9QmX1r7TnB5yLw8sHd2cJf6gKp0aUe4iOxVtRqM";
    private static final String CODE = "123456";
    private static final String CODE_STEP_BODY = "{\"attemptId\":\"" + ATTEMPT_ID + "\",\"code\":\"123456\"}";
    private static final String ATTEMPT_BODY = "{\"attemptId\":\"" + ATTEMPT_ID + "\"}";
    private static final String CODE_BODY = "{\"code\":\"123456\"}";
    private static final PersonTokens TOKENS = new PersonTokens("person-token-value", "refresh-token-value", 3600);
    private static final PersonTokens TOKENS_WITH_RECOVERY_CODES = new PersonTokens("person-token-value",
            "refresh-token-value", 3600, List.of("AAAA-BBBB-CCCC-DDDD", "EEEE-FFFF-GGGG-HHHH"));
    private static final PersonRecoveryCodes CODES = new PersonRecoveryCodes(List.of("AAAA-BBBB-CCCC-DDDD"));

    @Mock private PersonAuthService personAuthService;

    @Captor private ArgumentCaptor<PersonCodeStep> stepCaptor;
    @Captor private ArgumentCaptor<PersonProof> proofCaptor;
    @Captor private ArgumentCaptor<PersonCodeConfirmation> confirmationCaptor;
    @Captor private ArgumentCaptor<PersonPasswordChange> changeCaptor;

    @InjectMocks private PersonAuthController personAuthController;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient.bindToController(personAuthController)
                .controllerAdvice(new PersonAuthExceptionHandler())
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {SIGN_IN, SIGN_IN_CONFIRM})
    void signInWithCode_attemptAndCode_handedToTheServiceAndTokensWithoutRecoveryCodesAnswered(String route) {
        // setup
        stubSignInWithCode(Mono.just(TOKENS));

        // execution
        WebTestClient.ResponseSpec response = post(route, CODE_STEP_BODY);

        // verifications
        response.expectStatus().isOk()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"personToken\":\"person-token-value\",\"refreshToken\":\"refresh-token-value\","
                        + "\"expiresIn\":3600}", JsonCompareMode.STRICT);
        verify(personAuthService).signInWithCode(stepCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(stepCaptor.getValue())
                .extracting(PersonCodeStep::getAttemptId, PersonCodeStep::getCode)
                .containsExactly(ATTEMPT_ID, CODE);
    }

    @ParameterizedTest
    @ValueSource(strings = {SIGN_IN, SIGN_IN_CONFIRM})
    void signInWithCode_firstCodeOfANewApp_recoveryCodesBesideTheTokens(String route) {
        // setup
        stubSignInWithCode(Mono.just(TOKENS_WITH_RECOVERY_CODES));

        // execution
        WebTestClient.ResponseSpec response = post(route, CODE_STEP_BODY);

        // verifications
        response.expectStatus().isOk()
                .expectBody().json("{\"personToken\":\"person-token-value\",\"refreshToken\":\"refresh-token-value\","
                        + "\"expiresIn\":3600,\"recoveryCodes\":[\"AAAA-BBBB-CCCC-DDDD\",\"EEEE-FFFF-GGGG-HHHH\"]}",
                        JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SECOND_STEP_NEEDED", "SECOND_STEP_SETUP_NEEDED"})
    void signIn_secondStepNeeded_unauthorizedWithTheCodeAndTheAttempt(String code) {
        // setup
        PersonAuthRefusedException needed = PersonAuthRefusedException.atSecondStep(code, ATTEMPT_ID);
        lenient().when(personAuthService.signIn(any(PersonSignInRequest.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.error(needed));

        // execution
        WebTestClient.ResponseSpec response = post(SIGN_IN,
                "{\"address\":\"pat@customer.example\",\"password\":\"correct horse battery staple\"}");

        // verifications
        response.expectStatus().isUnauthorized()
                .expectBody().json("{\"code\":\"" + code + "\",\"attemptId\":\"" + ATTEMPT_ID + "\"}",
                        JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"attemptId\":\"a-1\"}",
            "{\"code\":\"123456\"}",
            "{\"attemptId\":\"a-1\",\"code\":\" \"}",
            "{\"attemptId\":\"\",\"code\":\"123456\"}",
            "{\"address\":\"pat@customer.example\",\"password\":\"correct horse\",\"code\":\"123456\"}",
            "{\"address\":\"pat@customer.example\",\"password\":\"correct horse\",\"attemptId\":\"a-1\"}",
            "{\"address\":\"pat@customer.example\",\"attemptId\":\"a-1\",\"code\":\"123456\"}",
            "{\"password\":\"correct horse\",\"attemptId\":\"a-1\",\"code\":\"123456\"}"
    })
    void signIn_halfAFormOrBothForms_badRequestAndServiceNotCalled(String body) {
        // setup
        String route = SIGN_IN;

        // execution
        WebTestClient.ResponseSpec response = post(route, body);

        // verifications
        assertInvalidRequest(response);
    }

    @Test
    void startSetUp_attempt_secretAndUriWithoutAnAttempt() {
        // setup
        PersonAuthenticatorSetUp setUp =
                new PersonAuthenticatorSetUp(null, "JBSWY3DPEHPK3PXP", "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP");
        lenient().when(personAuthService.startSetUp(eq(ATTEMPT_ID), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(setUp));

        // execution
        WebTestClient.ResponseSpec response = post(SIGN_IN_SECOND_STEP, ATTEMPT_BODY);

        // verifications
        response.expectStatus().isOk()
                .expectHeader().doesNotExist(SET_COOKIE)
                .expectBody().json("{\"secret\":\"JBSWY3DPEHPK3PXP\","
                        + "\"otpauthUri\":\"otpauth://totp/x?secret=JBSWY3DPEHPK3PXP\"}", JsonCompareMode.STRICT);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", value = {
            "{\"currentPassword\":\"correct horse\"} | correct horse | null",
            "{\"code\":\"123456\"}                   | null          | 123456"
    })
    void openChange_passwordOrCode_proofHandedOnAndAttemptSecretAndUriAnswered(String body, String password,
                                                                               String code) {
        // setup
        PersonAuthenticatorSetUp setUp = new PersonAuthenticatorSetUp(ATTEMPT_ID, "JBSWY3DPEHPK3PXP", "otpauth://totp/x");
        lenient().when(personAuthService.openChange(any(PersonProof.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(setUp));

        // execution
        WebTestClient.ResponseSpec response = post(SECOND_STEP, body);

        // verifications
        response.expectStatus().isOk()
                .expectBody().json("{\"attemptId\":\"" + ATTEMPT_ID + "\",\"secret\":\"JBSWY3DPEHPK3PXP\","
                        + "\"otpauthUri\":\"otpauth://totp/x\"}", JsonCompareMode.STRICT);
        verify(personAuthService).openChange(proofCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(proofCaptor.getValue())
                .extracting(PersonProof::getPersonToken, PersonProof::getCurrentPassword, PersonProof::getCode)
                .containsExactly(PERSON_TOKEN, password, code);
    }

    @Test
    void confirmChange_attemptAndCode_handedOnWithThePersonTokenAndRecoveryCodesAnswered() {
        // setup
        lenient().when(personAuthService.confirmChange(any(PersonCodeConfirmation.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(CODES));

        // execution
        WebTestClient.ResponseSpec response = post(SECOND_STEP_CONFIRM, CODE_STEP_BODY);

        // verifications
        response.expectStatus().isOk()
                .expectBody().json("{\"recoveryCodes\":[\"AAAA-BBBB-CCCC-DDDD\"]}", JsonCompareMode.STRICT);
        verify(personAuthService).confirmChange(confirmationCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(confirmationCaptor.getValue())
                .extracting(PersonCodeConfirmation::getPersonToken, PersonCodeConfirmation::getAttemptId,
                        PersonCodeConfirmation::getCode)
                .containsExactly(PERSON_TOKEN, ATTEMPT_ID, CODE);
    }

    @Test
    void renewRecoveryCodes_code_handedOnWithThePersonTokenAndRecoveryCodesAnswered() {
        // setup
        lenient().when(personAuthService.renewRecoveryCodes(any(PersonProof.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.just(CODES));

        // execution
        WebTestClient.ResponseSpec response = post(RECOVERY_CODES, CODE_BODY);

        // verifications
        response.expectStatus().isOk()
                .expectBody().json("{\"recoveryCodes\":[\"AAAA-BBBB-CCCC-DDDD\"]}", JsonCompareMode.STRICT);
        verify(personAuthService).renewRecoveryCodes(proofCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(proofCaptor.getValue())
                .extracting(PersonProof::getPersonToken, PersonProof::getCurrentPassword, PersonProof::getCode)
                .containsExactly(PERSON_TOKEN, null, CODE);
    }

    @Test
    void changePassword_codeInsteadOfTheCurrentPassword_codeHandedToTheService() {
        // setup
        lenient().when(personAuthService.changePassword(any(PersonPasswordChange.class), any(ServerHttpRequest.class)))
                .thenReturn(Mono.empty());

        // execution
        WebTestClient.ResponseSpec response =
                post(PASSWORD, "{\"code\":\"123456\",\"newPassword\":\"a brand new long passphrase\"}");

        // verifications
        response.expectStatus().isNoContent();
        verify(personAuthService).changePassword(changeCaptor.capture(), any(ServerHttpRequest.class));
        assertThat(changeCaptor.getValue())
                .extracting(PersonPasswordChange::getCurrentPassword, PersonPasswordChange::getCode,
                        PersonPasswordChange::getNewPassword)
                .containsExactly(null, CODE, "a brand new long passphrase");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            SIGN_IN_SECOND_STEP + " | {}",
            SIGN_IN_SECOND_STEP + " | {\"attemptId\":\" \"}",
            SIGN_IN_CONFIRM + "     | {\"attemptId\":\"a-1\"}",
            SIGN_IN_CONFIRM + "     | {\"code\":\"123456\"}",
            SECOND_STEP + "         | {}",
            SECOND_STEP + "         | {\"currentPassword\":\"\",\"code\":\" \"}",
            SECOND_STEP + "         | {\"currentPassword\":\"correct horse\",\"code\":\"123456\"}",
            SECOND_STEP_CONFIRM + " | {\"attemptId\":\"a-1\",\"code\":\"\"}",
            SECOND_STEP_CONFIRM + " | {\"code\":\"123456\"}",
            RECOVERY_CODES + "      | {}",
            RECOVERY_CODES + "      | {\"code\":null}",
            RECOVERY_CODES + "      | not-json",
            PASSWORD + "            | {\"currentPassword\":\"correct horse\",\"code\":\"123456\",\"newPassword\":\"x\"}"
    })
    void anyRoute_bodyWithoutWhatItNeedsOrWithTwoProofs_badRequestAndServiceNotCalled(String route, String body) {
        // setup
        String path = route.strip();

        // execution
        WebTestClient.ResponseSpec response = post(path, body);

        // verifications
        assertInvalidRequest(response);
    }

    private void assertInvalidRequest(WebTestClient.ResponseSpec response) {
        response.expectStatus().isBadRequest()
                .expectBody().json("{\"code\":\"INVALID_REQUEST\"}", JsonCompareMode.STRICT);
        verifyNoInteractions(personAuthService);
    }

    private void stubSignInWithCode(Mono<PersonTokens> answer) {
        lenient().when(personAuthService.signInWithCode(any(PersonCodeStep.class), any(ServerHttpRequest.class)))
                .thenReturn(answer);
    }

    private WebTestClient.ResponseSpec post(String route, String body) {
        return webTestClient.post().uri(route)
                .header(X_PERSON_TOKEN, PERSON_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
