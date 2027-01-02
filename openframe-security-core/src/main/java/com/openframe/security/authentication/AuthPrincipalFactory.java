package com.openframe.security.authentication;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.Jwt;

public class AuthPrincipalFactory {

    private final ObjectProvider<SignedInPersonSource> signedInPersonSource;

    public AuthPrincipalFactory(ObjectProvider<SignedInPersonSource> signedInPersonSource) {
        this.signedInPersonSource = signedInPersonSource;
    }

    public static AuthPrincipalFactory withoutSignIn() {
        return new AuthPrincipalFactory(null);
    }

    public AuthPrincipal fromJwt(Jwt jwt) {
        AuthPrincipal principal = AuthPrincipal.fromJwt(jwt);
        return withSignedInPerson(principal);
    }

    public AuthPrincipal withSignedInPerson(AuthPrincipal principal) {
        if (principal.getActorType() != ActorType.AGENT) {
            return principal;
        }
        SignedInPerson signedIn = signedInFor(principal);
        return principal.withSignedInPerson(signedIn);
    }

    private SignedInPerson signedInFor(AuthPrincipal agent) {
        SignedInPersonSource source = signedInPersonSource == null ? null : signedInPersonSource.getIfAvailable();
        return source == null ? SignedInPerson.nobody() : source.signedInFor(agent);
    }
}
