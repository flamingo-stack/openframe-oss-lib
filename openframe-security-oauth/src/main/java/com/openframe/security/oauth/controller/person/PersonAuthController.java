package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonRefreshRequest;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.service.person.PersonAuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/person-auth")
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class PersonAuthController {

    private final PersonAuthService personAuthService;

    @PostMapping("/sign-in")
    public Mono<PersonTokens> signIn(@Valid @RequestBody PersonSignInRequest body, ServerHttpRequest request) {
        return personAuthService.signIn(body, request);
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
}
