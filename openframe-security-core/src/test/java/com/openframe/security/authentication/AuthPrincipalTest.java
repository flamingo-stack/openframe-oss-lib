package com.openframe.security.authentication;

import com.openframe.security.jwt.PersonTokenClaims;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthPrincipalTest {

    private static final String TENANT_ID = "tenant-a";
    private static final String USER_ID = "user-1";
    private static final String ACCOUNT_ID = "account-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String SERVICE_TOKEN_USE = "internal-service";
    private static final String NOT_AN_ACCESS_TOKEN = "A person token is not an access token";

    @ParameterizedTest
    @MethodSource("personTokens")
    void fromJwt_personToken_refusedWhateverElseItClaims(Jwt personToken) {
        // setup
        Jwt token = personToken;

        // execution
        BadCredentialsException refusal = assertThrows(BadCredentialsException.class,
                () -> AuthPrincipal.fromJwt(token));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo(NOT_AN_ACCESS_TOKEN);
    }

    @Test
    void fromJwt_staffToken_adminActorWithTheUserIdAsToday() {
        // setup
        Jwt token = token("staff@example.com")
                .claim("userId", USER_ID)
                .claim("tenant_id", TENANT_ID)
                .claim("roles", List.of("ADMIN"))
                .build();

        // execution
        AuthPrincipal principal = AuthPrincipal.fromJwt(token);

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getActorType, AuthPrincipal::getId, AuthPrincipal::getTenantId)
                .containsExactly(ActorType.ADMIN, USER_ID, TENANT_ID);
    }

    @Test
    void fromJwt_deviceToken_agentActorWithItsMachineAsToday() {
        // setup
        Jwt token = token("agent_machine-1")
                .claim("machine_id", MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();

        // execution
        AuthPrincipal principal = AuthPrincipal.fromJwt(token);

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getActorType, AuthPrincipal::getMachineId)
                .containsExactly(ActorType.AGENT, MACHINE_ID);
    }

    @Test
    void fromJwt_serviceToken_readAsToday() {
        // setup
        Jwt token = token("openframe-service")
                .claim(PersonTokenClaims.TOKEN_USE, SERVICE_TOKEN_USE)
                .claim("tenant_id", TENANT_ID)
                .build();

        // execution
        AuthPrincipal principal = AuthPrincipal.fromJwt(token);

        // verifications
        assertThat(principal)
                .extracting(AuthPrincipal::getActorType, AuthPrincipal::getId, AuthPrincipal::getTenantId)
                .containsExactly(ActorType.ADMIN, "openframe-service", TENANT_ID);
    }

    private static Stream<Arguments> personTokens() {
        Jwt asIssued = personToken().build();
        Jwt namingAStaffUser = personToken().claim("userId", USER_ID).claim("roles", List.of("ADMIN")).build();
        Jwt namingADevice = personToken().claim("roles", List.of("AGENT")).build();
        return Stream.of(Arguments.of(asIssued), Arguments.of(namingAStaffUser), Arguments.of(namingADevice));
    }

    private static Jwt.Builder personToken() {
        return token(ACCOUNT_ID)
                .claim(PersonTokenClaims.TOKEN_USE, PersonTokenClaims.CLIENT_PERSON)
                .claim(PersonTokenClaims.TENANT_ID, TENANT_ID)
                .claim(PersonTokenClaims.MACHINE_ID, MACHINE_ID)
                .claim(PersonTokenClaims.PERSON_ID, "profile-1")
                .claim(PersonTokenClaims.SESSION_ID, "session-1");
    }

    private static Jwt.Builder token(String subject) {
        return Jwt.withTokenValue("token").header("alg", "RS256").subject(subject);
    }
}
