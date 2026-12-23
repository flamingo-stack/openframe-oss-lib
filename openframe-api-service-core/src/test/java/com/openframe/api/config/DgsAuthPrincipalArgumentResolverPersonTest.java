package com.openframe.api.config;

import com.openframe.security.authentication.AuthPrincipal;
import com.openframe.security.authentication.SignedInPerson;
import com.openframe.security.authentication.SignedInPersonSource;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DgsAuthPrincipalArgumentResolverPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";

    @Mock private ObjectProvider<SignedInPersonSource> signedInPersonSourceProvider;
    @Mock private SignedInPersonSource signedInPersonSource;

    @InjectMocks private DgsAuthPrincipalArgumentResolver resolver;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void contribute_deviceRequestAndSomebodySignedIn_dataFetchersGetThePrincipalWithThePerson() {
        // setup
        authenticateWith(deviceToken());
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(signedInPersonSource);
        when(signedInPersonSource.signedInFor(any(AuthPrincipal.class)))
                .thenReturn(SignedInPerson.of(PERSON_ID, SESSION_ID));
        GraphQLContext.Builder context = GraphQLContext.newContext();

        // execution
        resolver.contribute(context, Map.of(), null);

        // verifications
        assertThat(resolver.resolveArgument(null, environmentOf(context)))
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId,
                        AuthPrincipal::getPersonSessionId)
                .containsExactly(MACHINE_ID, PERSON_ID, SESSION_ID);
    }

    @Test
    void contribute_deviceRequestAndNoSourceInThisService_principalWithoutAPerson() {
        // setup
        authenticateWith(deviceToken());
        when(signedInPersonSourceProvider.getIfAvailable()).thenReturn(null);
        GraphQLContext.Builder context = GraphQLContext.newContext();

        // execution
        resolver.contribute(context, Map.of(), null);

        // verifications
        assertThat(resolver.resolveArgument(null, environmentOf(context)))
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getMachineId, AuthPrincipal::getPersonId)
                .containsExactly(MACHINE_ID, null);
    }

    @Test
    void contribute_staffRequest_sourceNeverAsked() {
        // setup
        Jwt staffToken = Jwt.withTokenValue("staff-token")
                .header("alg", "RS256")
                .subject("anna@acme.example")
                .claim("userId", "user-1")
                .claim("roles", List.of("ADMIN"))
                .build();
        authenticateWith(staffToken);
        GraphQLContext.Builder context = GraphQLContext.newContext();

        // execution
        resolver.contribute(context, Map.of(), null);

        // verifications
        assertThat(resolver.resolveArgument(null, environmentOf(context)))
                .asInstanceOf(type(AuthPrincipal.class))
                .extracting(AuthPrincipal::getId, AuthPrincipal::getPersonId)
                .containsExactly("user-1", null);
        verifyNoInteractions(signedInPersonSourceProvider, signedInPersonSource);
    }

    private static void authenticateWith(Jwt token) {
        Authentication authentication = new JwtAuthenticationToken(token);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static DataFetchingEnvironment environmentOf(GraphQLContext.Builder context) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .graphQLContext(context.build())
                .build();
    }

    private static Jwt deviceToken() {
        return Jwt.withTokenValue("device-token")
                .header("alg", "RS256")
                .subject(MACHINE_ID)
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();
    }
}
