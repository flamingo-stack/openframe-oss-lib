package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import static org.springframework.util.StringUtils.hasText;

@Service
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class PersonAuthService {

    private static final String SESSION_ENDED = "SESSION_ENDED";
    private static final String WRONG_CREDENTIALS = "WRONG_CREDENTIALS";
    private static final String WRONG_CODE = "WRONG_CODE";
    private static final String ATTEMPT_EXPIRED = "ATTEMPT_EXPIRED";
    private static final String PASSWORD_TOO_LONG = "PASSWORD_TOO_LONG";
    private static final int LONGEST_ACCEPTED_PASSWORD = 256;
    private static final int LONGEST_ACCEPTED_ATTEMPT_ID = 128;
    private static final int LONGEST_ACCEPTED_CODE = 64;

    private final DeviceTokenCheck deviceTokenCheck;
    private final PersonTokenClient personTokenClient;

    public Mono<PersonTokens> signIn(PersonSignInRequest credentials, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> personTokenClient.signIn(device, credentials, request));
    }

    public Mono<PersonTokens> refresh(String refreshToken, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> personTokenClient.refresh(device, refreshToken, request));
    }

    public Mono<Void> signOut(String refreshToken, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> personTokenClient.signOut(device, refreshToken, request));
    }

    public Mono<Void> changePassword(PersonPasswordChange change, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> changePasswordOn(device, change, request));
    }

    public Mono<PersonTokens> signInWithCode(PersonCodeStep step, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> signInWithCodeOn(device, step, request));
    }

    public Mono<PersonAuthenticatorSetUp> startSetUp(String attemptId, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> startSetUpOn(device, attemptId, request));
    }

    public Mono<PersonAuthenticatorSetUp> openChange(PersonProof proof, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> openChangeOn(device, proof, request));
    }

    public Mono<PersonRecoveryCodes> confirmChange(PersonCodeConfirmation confirmation, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> confirmChangeOn(device, confirmation, request));
    }

    public Mono<PersonRecoveryCodes> renewRecoveryCodes(PersonProof proof, ServerHttpRequest request) {
        return deviceTokenCheck.check(request)
                .flatMap(device -> renewRecoveryCodesOn(device, proof, request));
    }

    private Mono<PersonTokens> signInWithCodeOn(CheckedDevice device, PersonCodeStep step, ServerHttpRequest request) {
        String attemptId = step.getAttemptId();
        String code = step.getCode();
        if (isLongerThan(LONGEST_ACCEPTED_ATTEMPT_ID, attemptId)) {
            return refused(HttpStatus.UNAUTHORIZED, ATTEMPT_EXPIRED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_CODE, code)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        return personTokenClient.signInWithCode(device, step, request);
    }

    private Mono<PersonAuthenticatorSetUp> startSetUpOn(CheckedDevice device, String attemptId,
                                                        ServerHttpRequest request) {
        if (isLongerThan(LONGEST_ACCEPTED_ATTEMPT_ID, attemptId)) {
            return refused(HttpStatus.UNAUTHORIZED, ATTEMPT_EXPIRED);
        }
        return personTokenClient.startSetUp(device, attemptId, request);
    }

    private Mono<PersonAuthenticatorSetUp> openChangeOn(CheckedDevice device, PersonProof proof,
                                                        ServerHttpRequest request) {
        String personToken = proof.getPersonToken();
        String currentPassword = proof.getCurrentPassword();
        String code = proof.getCode();
        if (!hasText(personToken)) {
            return refused(HttpStatus.UNAUTHORIZED, SESSION_ENDED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_PASSWORD, currentPassword)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
        }
        if (isLongerThan(LONGEST_ACCEPTED_CODE, code)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        return personTokenClient.openChange(device, proof, request);
    }

    private Mono<PersonRecoveryCodes> confirmChangeOn(CheckedDevice device, PersonCodeConfirmation confirmation,
                                                      ServerHttpRequest request) {
        String personToken = confirmation.getPersonToken();
        String attemptId = confirmation.getAttemptId();
        String code = confirmation.getCode();
        if (!hasText(personToken)) {
            return refused(HttpStatus.UNAUTHORIZED, SESSION_ENDED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_ATTEMPT_ID, attemptId)) {
            return refused(HttpStatus.UNAUTHORIZED, ATTEMPT_EXPIRED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_CODE, code)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        return personTokenClient.confirmChange(device, confirmation, request);
    }

    private Mono<PersonRecoveryCodes> renewRecoveryCodesOn(CheckedDevice device, PersonProof proof,
                                                           ServerHttpRequest request) {
        String personToken = proof.getPersonToken();
        String code = proof.getCode();
        if (!hasText(personToken)) {
            return refused(HttpStatus.UNAUTHORIZED, SESSION_ENDED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_CODE, code)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        return personTokenClient.renewRecoveryCodes(device, proof, request);
    }

    private Mono<Void> changePasswordOn(CheckedDevice device, PersonPasswordChange change, ServerHttpRequest request) {
        String personToken = change.getPersonToken();
        String currentPassword = change.getCurrentPassword();
        String code = change.getCode();
        String newPassword = change.getNewPassword();
        if (!hasText(personToken)) {
            return refused(HttpStatus.UNAUTHORIZED, SESSION_ENDED);
        }
        if (isLongerThan(LONGEST_ACCEPTED_PASSWORD, currentPassword)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
        }
        if (isLongerThan(LONGEST_ACCEPTED_CODE, code)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        if (isLongerThan(LONGEST_ACCEPTED_PASSWORD, newPassword)) {
            return refused(HttpStatus.BAD_REQUEST, PASSWORD_TOO_LONG);
        }
        return personTokenClient.changePassword(device, change, request);
    }

    private static boolean isLongerThan(int longestAccepted, String value) {
        return value != null && value.length() > longestAccepted;
    }

    private static <T> Mono<T> refused(HttpStatus status, String code) {
        return Mono.error(() -> new PersonAuthRefusedException(status, code));
    }
}
