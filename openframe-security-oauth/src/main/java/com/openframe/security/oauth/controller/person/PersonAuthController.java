package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonAttemptRequest;
import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonCodeRequest;
import com.openframe.security.oauth.dto.person.PersonPasswordChangeRequest;
import com.openframe.security.oauth.dto.person.PersonProofRequest;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodesRequest;
import com.openframe.security.oauth.dto.person.PersonRefreshRequest;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.service.person.PersonAuthService;
import com.openframe.security.oauth.service.person.PersonCodeConfirmation;
import com.openframe.security.oauth.service.person.PersonCodeStep;
import com.openframe.security.oauth.service.person.PersonPasswordChange;
import com.openframe.security.oauth.service.person.PersonProof;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import static com.openframe.core.constants.HttpHeaders.X_PERSON_TOKEN;

@RestController
@RequestMapping("/person-auth")
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class PersonAuthController {

    private final PersonAuthService personAuthService;

    @PostMapping("/sign-in")
    public Mono<PersonTokens> signIn(@Valid @RequestBody PersonSignInRequest body, ServerHttpRequest request) {
        if (body.isCodeStep()) {
            String attemptId = body.getAttemptId();
            String code = body.getCode();
            return signInWithCode(attemptId, code, request);
        }
        return personAuthService.signIn(body, request);
    }

    @PostMapping("/sign-in/second-step")
    public Mono<PersonAuthenticatorSetUp> startSetUp(@Valid @RequestBody PersonAttemptRequest body,
                                                     ServerHttpRequest request) {
        String attemptId = body.getAttemptId();
        return personAuthService.startSetUp(attemptId, request);
    }

    @PostMapping("/sign-in/confirm")
    public Mono<PersonTokens> confirmSetUp(@Valid @RequestBody PersonCodeRequest body, ServerHttpRequest request) {
        String attemptId = body.getAttemptId();
        String code = body.getCode();
        return signInWithCode(attemptId, code, request);
    }

    @PostMapping("/refresh")
    public Mono<PersonTokens> refresh(@Valid @RequestBody PersonRefreshRequest body, ServerHttpRequest request) {
        String refreshToken = body.getRefreshToken();
        return personAuthService.refresh(refreshToken, request);
    }

    @PostMapping("/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> signOut(@Valid @RequestBody PersonRefreshRequest body, ServerHttpRequest request) {
        String refreshToken = body.getRefreshToken();
        return personAuthService.signOut(refreshToken, request);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> changePassword(@RequestHeader(name = X_PERSON_TOKEN, defaultValue = "") String personToken,
                                     @Valid @RequestBody PersonPasswordChangeRequest body,
                                     ServerHttpRequest request) {
        String currentPassword = body.getCurrentPassword();
        String code = body.getCode();
        String newPassword = body.getNewPassword();
        PersonPasswordChange change = PersonPasswordChange.builder()
                .personToken(personToken)
                .currentPassword(currentPassword)
                .code(code)
                .newPassword(newPassword)
                .build();
        return personAuthService.changePassword(change, request);
    }

    @PostMapping("/second-step")
    public Mono<PersonAuthenticatorSetUp> openChange(
            @RequestHeader(name = X_PERSON_TOKEN, defaultValue = "") String personToken,
            @Valid @RequestBody PersonProofRequest body, ServerHttpRequest request) {
        String currentPassword = body.getCurrentPassword();
        String code = body.getCode();
        PersonProof proof = PersonProof.builder()
                .personToken(personToken)
                .currentPassword(currentPassword)
                .code(code)
                .build();
        return personAuthService.openChange(proof, request);
    }

    @PostMapping("/second-step/confirm")
    public Mono<PersonRecoveryCodes> confirmChange(
            @RequestHeader(name = X_PERSON_TOKEN, defaultValue = "") String personToken,
            @Valid @RequestBody PersonCodeRequest body, ServerHttpRequest request) {
        String attemptId = body.getAttemptId();
        String code = body.getCode();
        PersonCodeConfirmation confirmation = PersonCodeConfirmation.builder()
                .personToken(personToken)
                .attemptId(attemptId)
                .code(code)
                .build();
        return personAuthService.confirmChange(confirmation, request);
    }

    @PostMapping("/recovery-codes")
    public Mono<PersonRecoveryCodes> renewRecoveryCodes(
            @RequestHeader(name = X_PERSON_TOKEN, defaultValue = "") String personToken,
            @Valid @RequestBody PersonRecoveryCodesRequest body, ServerHttpRequest request) {
        String code = body.getCode();
        PersonProof proof = PersonProof.builder().personToken(personToken).code(code).build();
        return personAuthService.renewRecoveryCodes(proof, request);
    }

    private Mono<PersonTokens> signInWithCode(String attemptId, String code, ServerHttpRequest request) {
        PersonCodeStep step = PersonCodeStep.builder().attemptId(attemptId).code(code).build();
        return personAuthService.signInWithCode(step, request);
    }
}
