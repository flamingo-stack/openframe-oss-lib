package com.openframe.api.config;

import com.openframe.security.authentication.AuthPrincipal;
import com.openframe.security.authentication.SignedInPerson;
import com.openframe.security.authentication.SignedInPersonSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthenticationConfigPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Mock private ObjectProvider<SignedInPersonSource> signedInPersonSourceProvider;
    @Mock private SignedInPersonSource signedInPersonSource;
    @Mock private NativeWebRequest webRequest;

    @InjectMocks private AuthenticationConfig authenticationConfig;

    @Test
    void addArgumentResolvers_deviceRequestAndSomebodySignedIn_restControllersGetThePrincipalWithThePerson()
            throws Exception {
        // setup
        List<HandlerMethodArgumentResolver> resolvers = new ArrayList<>();
        Jwt deviceToken = Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(MACHINE_ID)
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();
        JwtAuthenticationToken deviceAuthentication = new JwtAuthenticationToken(deviceToken);
        SignedInPerson somebody = SignedInPerson.of(PERSON_ID, SESSION_ID);
        when(webRequest.getUserPrincipal()).thenReturn(deviceAuthentication);
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class))).thenReturn(somebody);

        // execution
        authenticationConfig.addArgumentResolvers(resolvers);

        // verifications
        assertThat(resolvers).hasSize(1);
        assertThat(resolvers.getFirst().resolveArgument(null, null, webRequest, null))
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, PERSON_ID, SESSION_ID);
    }
}
