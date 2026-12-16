package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Neither access authentication is ever saved in a session, so no stored copy outlives a role change. */
class AccessAuthenticationTransientTest {

    private static final Jwt JWT = Jwt.withTokenValue("token").header("alg", "none").subject("person-1").build();

    @Test
    void anApiKeyAuthentication_isNotSavedInTheSession() {
        AuthPrincipal owner = AuthPrincipal.builder().id("u-1").build();
        Access key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());

        assertThat(savedSessionOf(new AccessAuthentication(owner, null, key, List.of(LegacyRoles.ADMIN)))).isFalse();
    }

    @Test
    void aTokenAuthentication_isNotSavedInTheSession() {
        Authentication authentication =
                new AccessJwtAuthentication(new JwtAuthenticationToken(JWT), Access.staff(BuiltInRole.ADMIN));

        assertThat(savedSessionOf(authentication)).isFalse();
    }

    private static boolean savedSessionOf(Authentication authentication) {
        HttpSessionSecurityContextRepository repository = new HttpSessionSecurityContextRepository();
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        repository.saveContext(new SecurityContextImpl(authentication), request, response);

        return request.getSession(false) != null;
    }
}
