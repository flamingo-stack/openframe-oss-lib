package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import lombok.RequiredArgsConstructor;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
@ConditionalOnPersonAuth
public class PersonAuthService {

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
}
