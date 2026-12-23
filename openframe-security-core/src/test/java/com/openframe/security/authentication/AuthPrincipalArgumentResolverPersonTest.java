package com.openframe.security.authentication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.NativeWebRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthPrincipalArgumentResolverPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Mock private ObjectProvider<SignedInPersonSource> signedInPersonSourceProvider;
    @Mock private SignedInPersonSource signedInPersonSource;
    @Mock private NativeWebRequest webRequest;

    @Test
    void resolveArgument_deviceRequestAndSomebodySignedIn_principalCarriesThePersonAndTheSession() throws Exception {
        // setup
        AuthPrincipalArgumentResolver resolver = new AuthPrincipalArgumentResolver(signedInPersonSourceProvider);
        when(webRequest.getUserPrincipal()).thenReturn(deviceAuthentication());
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class)))
                .thenReturn(SignedInPerson.of(PERSON_ID, SESSION_ID));

        // execution
        Object resolved = resolver.resolveArgument(null, null, webRequest, null);

        // verifications
        assertThat(resolved)
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, PERSON_ID, SESSION_ID);
    }

    @Test
    void resolveArgument_deviceRequestAndNoSourceInThisService_principalWithoutAPerson() throws Exception {
        // setup
        AuthPrincipalArgumentResolver resolver = new AuthPrincipalArgumentResolver(signedInPersonSourceProvider);
        when(webRequest.getUserPrincipal()).thenReturn(deviceAuthentication());
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(null);

        // execution
        Object resolved = resolver.resolveArgument(null, null, webRequest, null);

        // verifications
        assertThat(resolved)
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId)
                .containsExactly(MACHINE_ID, null);
    }

    @Test
    void resolveArgument_resolverBuiltWithoutASource_principalWithoutAPersonAsToday() throws Exception {
        // setup
        AuthPrincipalArgumentResolver resolver = new AuthPrincipalArgumentResolver();
        when(webRequest.getUserPrincipal()).thenReturn(deviceAuthentication());

        // execution
        Object resolved = resolver.resolveArgument(null, null, webRequest, null);

        // verifications
        assertThat(resolved)
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId)
                .containsExactly(MACHINE_ID, null);
    }

    private static JwtAuthenticationToken deviceAuthentication() {
        Jwt deviceToken = Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(MACHINE_ID)
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();
        return new JwtAuthenticationToken(deviceToken);
    }
}
