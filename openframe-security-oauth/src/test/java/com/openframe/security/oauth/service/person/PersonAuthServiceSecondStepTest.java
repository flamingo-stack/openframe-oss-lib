package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonAuthServiceSecondStepTest {

    private static final String PERSON_TOKEN = "person-token-value";
    private static final String ATTEMPT_OF_128 = "a".repeat(128);
    private static final String ATTEMPT_OF_129 = "a".repeat(129);
    private static final String CODE_OF_64 = "7".repeat(64);
    private static final String CODE_OF_65 = "7".repeat(65);
    private static final String PASSWORD_OF_256 = "p".repeat(256);
    private static final String PASSWORD_OF_257 = "p".repeat(257);
    private static final PersonTokens TOKENS = new PersonTokens("person-token-value", "refresh-token-value", 3600);
    private static final PersonAuthenticatorSetUp SET_UP = new PersonAuthenticatorSetUp(null, "secret", "otpauth://x");
    private static final PersonRecoveryCodes CODES = new PersonRecoveryCodes(List.of("AAAA-BBBB-CCCC-DDDD"));

    @Mock private DeviceTokenCheck deviceTokenCheck;
    @Mock private PersonTokenClient personTokenClient;

    @InjectMocks private PersonAuthService personAuthService;

    private ServerHttpRequest request;
    private CheckedDevice device;

    @BeforeEach
    void setUp() {
        request = MockServerHttpRequest.post("https://acme.example.com/person-auth/sign-in").build();
        device = new CheckedDevice("tenant-1", "machine-1");
    }

    @Test
    void signInWithCode_longestAcceptedAttemptAndCode_authServerAskedForTheCheckedDevice() {
        // setup
        PersonCodeStep step = PersonCodeStep.builder().attemptId(ATTEMPT_OF_128).code(CODE_OF_64).build();
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.signInWithCode(device, step, request)).thenReturn(Mono.just(TOKENS));

        // execution
        Mono<PersonTokens> signedIn = personAuthService.signInWithCode(step, request);

        // verifications
        StepVerifier.create(signedIn).expectNext(TOKENS).verifyComplete();
    }

    @Test
    void startSetUp_longestAcceptedAttempt_authServerAskedForTheCheckedDevice() {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.startSetUp(device, ATTEMPT_OF_128, request)).thenReturn(Mono.just(SET_UP));

        // execution
        Mono<PersonAuthenticatorSetUp> started = personAuthService.startSetUp(ATTEMPT_OF_128, request);

        // verifications
        StepVerifier.create(started).expectNext(SET_UP).verifyComplete();
    }

    @Test
    void openChange_longestAcceptedPassword_authServerAskedForTheCheckedDevice() {
        // setup
        PersonProof proof = proof(PERSON_TOKEN, PASSWORD_OF_256, null);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.openChange(device, proof, request)).thenReturn(Mono.just(SET_UP));

        // execution
        Mono<PersonAuthenticatorSetUp> opened = personAuthService.openChange(proof, request);

        // verifications
        StepVerifier.create(opened).expectNext(SET_UP).verifyComplete();
    }

    @Test
    void confirmChange_attemptAndCode_authServerAskedForTheCheckedDevice() {
        // setup
        PersonCodeConfirmation confirmation = confirmation(PERSON_TOKEN, ATTEMPT_OF_128, CODE_OF_64);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.confirmChange(device, confirmation, request)).thenReturn(Mono.just(CODES));

        // execution
        Mono<PersonRecoveryCodes> confirmed = personAuthService.confirmChange(confirmation, request);

        // verifications
        StepVerifier.create(confirmed).expectNext(CODES).verifyComplete();
    }

    @Test
    void renewRecoveryCodes_code_authServerAskedForTheCheckedDevice() {
        // setup
        PersonProof proof = proof(PERSON_TOKEN, null, CODE_OF_64);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));
        when(personTokenClient.renewRecoveryCodes(device, proof, request)).thenReturn(Mono.just(CODES));

        // execution
        Mono<PersonRecoveryCodes> renewed = personAuthService.renewRecoveryCodes(proof, request);

        // verifications
        StepVerifier.create(renewed).expectNext(CODES).verifyComplete();
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void anyCall_deviceRefused_thatRefusalFirstAndAuthServerNotAsked(Call call) {
        // setup
        PersonAuthRefusedException deviceRefused = PersonAuthRefusedException.of(PersonAuthRefusal.DEVICE_TOKEN_REQUIRED);
        when(deviceTokenCheck.check(request)).thenReturn(Mono.error(deviceRefused));

        // execution
        Mono<?> answered = call.with.apply(personAuthService, request);

        // verifications
        StepVerifier.create(answered)
                .expectErrorSatisfies(failure -> assertThat(failure).isSameAs(deviceRefused))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    @ParameterizedTest
    @MethodSource("refusedBeforeTheAuthServer")
    void anyCall_noPersonTokenOrAValueLongerThanAccepted_refusedAndAuthServerNotAsked(
            BiFunction<PersonAuthService, ServerHttpRequest, Mono<?>> call, HttpStatus status, String code) {
        // setup
        when(deviceTokenCheck.check(request)).thenReturn(Mono.just(device));

        // execution
        Mono<?> answered = call.apply(personAuthService, request);

        // verifications
        StepVerifier.create(answered)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(PersonAuthRefusedException.class)
                        .extracting(PersonAuthRefusedException.class::cast)
                        .extracting(PersonAuthRefusedException::getStatus, PersonAuthRefusedException::getCode,
                                PersonAuthRefusedException::getAttemptId)
                        .containsExactly(status, code, null))
                .verify();
        verifyNoInteractions(personTokenClient);
    }

    private static Stream<Arguments> refusedBeforeTheAuthServer() {
        return Stream.of(
                refused((service, sent) -> service.signInWithCode(step(ATTEMPT_OF_129, "123456"), sent), "ATTEMPT_EXPIRED"),
                refused((service, sent) -> service.signInWithCode(step("a-1", CODE_OF_65), sent), "WRONG_CODE"),
                refused((service, sent) -> service.startSetUp(ATTEMPT_OF_129, sent), "ATTEMPT_EXPIRED"),
                refused((service, sent) -> service.openChange(proof("", "correct horse", null), sent), "SESSION_ENDED"),
                refused((service, sent) -> service.openChange(proof(PERSON_TOKEN, PASSWORD_OF_257, null), sent),
                        "WRONG_CREDENTIALS"),
                refused((service, sent) -> service.openChange(proof(PERSON_TOKEN, null, CODE_OF_65), sent), "WRONG_CODE"),
                refused((service, sent) -> service.confirmChange(confirmation(" ", "a-1", "123456"), sent), "SESSION_ENDED"),
                refused((service, sent) -> service.confirmChange(confirmation(PERSON_TOKEN, ATTEMPT_OF_129, "123456"), sent),
                        "ATTEMPT_EXPIRED"),
                refused((service, sent) -> service.confirmChange(confirmation(PERSON_TOKEN, "a-1", CODE_OF_65), sent),
                        "WRONG_CODE"),
                refused((service, sent) -> service.renewRecoveryCodes(proof(null, null, "123456"), sent), "SESSION_ENDED"),
                refused((service, sent) -> service.renewRecoveryCodes(proof(PERSON_TOKEN, null, CODE_OF_65), sent),
                        "WRONG_CODE"),
                refused((service, sent) -> service.changePassword(PersonPasswordChange.builder()
                        .personToken(PERSON_TOKEN).code(CODE_OF_65).newPassword("a brand new long passphrase").build(), sent),
                        "WRONG_CODE"));
    }

    private static Arguments refused(BiFunction<PersonAuthService, ServerHttpRequest, Mono<?>> call, String code) {
        return Arguments.of(call, HttpStatus.UNAUTHORIZED, code);
    }

    private static PersonCodeStep step(String attemptId, String code) {
        return PersonCodeStep.builder().attemptId(attemptId).code(code).build();
    }

    private static PersonProof proof(String personToken, String currentPassword, String code) {
        return PersonProof.builder().personToken(personToken).currentPassword(currentPassword).code(code).build();
    }

    private static PersonCodeConfirmation confirmation(String personToken, String attemptId, String code) {
        return PersonCodeConfirmation.builder().personToken(personToken).attemptId(attemptId).code(code).build();
    }

    private enum Call {
        SIGN_IN_WITH_CODE((service, sent) -> service.signInWithCode(step(ATTEMPT_OF_129, CODE_OF_65), sent)),
        START_SET_UP((service, sent) -> service.startSetUp(ATTEMPT_OF_129, sent)),
        OPEN_CHANGE((service, sent) -> service.openChange(proof("", null, CODE_OF_65), sent)),
        CONFIRM_CHANGE((service, sent) -> service.confirmChange(confirmation("", ATTEMPT_OF_129, CODE_OF_65), sent)),
        RENEW_RECOVERY_CODES((service, sent) -> service.renewRecoveryCodes(proof("", null, CODE_OF_65), sent));

        private final BiFunction<PersonAuthService, ServerHttpRequest, Mono<?>> with;

        Call(BiFunction<PersonAuthService, ServerHttpRequest, Mono<?>> with) {
            this.with = with;
        }
    }
}
