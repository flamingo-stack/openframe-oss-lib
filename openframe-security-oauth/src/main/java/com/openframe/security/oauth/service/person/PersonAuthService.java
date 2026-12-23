package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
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
    private static final String PASSWORD_TOO_LONG = "PASSWORD_TOO_LONG";
    private static final int LONGEST_ACCEPTED_PASSWORD = 256;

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

    private Mono<Void> changePasswordOn(CheckedDevice device, PersonPasswordChange change, ServerHttpRequest request) {
        String personToken = change.getPersonToken();
        String currentPassword = change.getCurrentPassword();
        String newPassword = change.getNewPassword();
        if (!hasText(personToken)) {
            return refused(HttpStatus.UNAUTHORIZED, SESSION_ENDED);
        }
        if (isLongerThanAccepted(currentPassword)) {
            return refused(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
        }
        if (isLongerThanAccepted(newPassword)) {
            return refused(HttpStatus.BAD_REQUEST, PASSWORD_TOO_LONG);
        }
        return personTokenClient.changePassword(device, change, request);
    }

    private static boolean isLongerThanAccepted(String password) {
        return password != null && password.length() > LONGEST_ACCEPTED_PASSWORD;
    }

    private static Mono<Void> refused(HttpStatus status, String code) {
        return Mono.error(() -> new PersonAuthRefusedException(status, code));
    }
}
