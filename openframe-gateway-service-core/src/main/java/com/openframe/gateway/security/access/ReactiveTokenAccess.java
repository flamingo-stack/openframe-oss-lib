package com.openframe.gateway.security.access;

import com.openframe.access.AccessLookupException;
import com.openframe.access.TokenShape;
import com.openframe.access.UnknownUserException;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;

/**
 * A verified token's access in the gateway, read exactly as the servlet {@code TokenAccess} reads it
 * ({@link TokenShape}): a device without a role, a person from this tenant's store, super-tenant Admins as Admin.
 * A refusal errors with an {@code AuthenticationException} (401), a store failure with
 * {@link AccessUnavailableException} (503).
 */
public class ReactiveTokenAccess {

    private final ReactiveAccessResolver resolver;
    private final String superTenantId;

    public ReactiveTokenAccess(ReactiveAccessResolver resolver, String superTenantId) {
        this.resolver = resolver;
        this.superTenantId = superTenantId;
    }

    public Mono<Access> resolve(Jwt jwt) {
        return Mono.fromSupplier(() -> TokenShape.of(jwt))
                .flatMap(this::accessOf);
    }

    private Mono<Access> accessOf(TokenShape token) {
        if (token.isDevice()) {
            return Mono.just(TokenShape.deviceAccess());
        }
        return resolver.resolveUser(PrincipalType.STAFF, token.tenantId(), token.userId())
                .cast(Access.class)
                .onErrorResume(UnknownUserException.class,
                        unknown -> Mono.fromSupplier(() -> token.ofUnknownPerson(unknown, superTenantId)))
                .onErrorMap(AccessLookupException.class,
                        failure -> new AccessUnavailableException("Access lookup failed", failure));
    }
}
