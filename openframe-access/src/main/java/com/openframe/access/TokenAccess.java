package com.openframe.access;

import com.openframe.data.document.user.User;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.TokenAccessResolver;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.Map;

/**
 * A gateway-verified token's access: a person's from this tenant's store, a device's without a role. Any other
 * token shape is refused (401); a store failure is a 503, never a 401.
 */
public class TokenAccess implements TokenAccessResolver {

    private final AccessResolver resolver;

    /** Flamingo's own tenant; its staff work in every tenant but are only in their own tenant's store. */
    private final String superTenantId;

    public TokenAccess(AccessResolver resolver, String superTenantId) {
        this.resolver = resolver;
        this.superTenantId = superTenantId;
    }

    @Override
    public Access resolve(Jwt jwt) {
        TokenShape token = TokenShape.of(jwt);
        if (token.isDevice()) {
            return TokenShape.deviceAccess();
        }
        return person(token);
    }

    /**
     * This tenant's record of the person. Super-tenant staff are not in it: an Admin of the super tenant is Admin
     * here, as the gateway allows today; on the super tenant's own pods they are found and resolved normally.
     */
    private Access person(TokenShape token) {
        return person(PrincipalType.STAFF, token);
    }

    /** The access of people just read from this tenant's store, by user id ({@link AccessResolver#accessOf}). */
    Map<String, Access.WithRole> people(PrincipalType type, Collection<User> people) {
        try {
            return resolver.accessOf(type, people);
        } catch (AccessLookupException failure) {
            throw new AccessUnavailableException("Access lookup failed", failure);
        }
    }

    /** The same lookup as {@code type}: the person ({@code STAFF}) or Mingo acting for them ({@code MINGO}). */
    Access person(PrincipalType type, TokenShape token) {
        try {
            return resolver.resolveUser(type, token.tenantId(), token.userId());
        } catch (UnknownUserException unknown) {
            return token.ofUnknownPerson(unknown, superTenantId, type);
        } catch (AccessLookupException failure) {
            throw new AccessUnavailableException("Access lookup failed", failure);
        }
    }
}
