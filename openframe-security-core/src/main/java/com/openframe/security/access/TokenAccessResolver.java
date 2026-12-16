package com.openframe.security.access;

import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Resolves a gateway-verified token's {@link Access}. The servlet chain uses it only when such a bean exists;
 * without one it keeps today's roles-claim authorities.
 */
public interface TokenAccessResolver {

    /**
     * @throws AccessUnavailableException when the store cannot answer (503)
     * @throws AuthenticationException    when the token is refused (401)
     */
    Access resolve(Jwt jwt);
}
