package com.openframe.access;

import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TokenShapeTest {

    private static final String NOT_AN_ACCESS_TOKEN = "A person token is not an access token";

    @Test
    void aPersonToken_namesItsTenantAndPerson() {
        TokenShape person = TokenShape.of(token(List.of("ADMIN")).claim("userId", "u-1").claim("tenant_id", "t-1").build());

        assertThat(person.isPerson()).isTrue();
        assertThat(person.isDevice()).isFalse();
        assertThat(person.tenantId()).isEqualTo("t-1");
        assertThat(person.userId()).isEqualTo("u-1");
    }

    @Test
    void aDeviceToken_namesNoPersonAndSaysSoInsteadOfNull() {
        TokenShape device = TokenShape.of(token(List.of("AGENT")).claim("tenant_id", "t-1").build());

        assertThat(device.isDevice()).isTrue();
        assertThat(device.isPerson()).isFalse();
        assertThatThrownBy(device::tenantId).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(device::userId).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aDevicePrincipal_namesNoPersonEvenWithATenant() {
        AuthPrincipal principal = AuthPrincipal.builder().id("client-1").tenantId("tenant-a").machineId("machine-1")
                .roles(List.of("AGENT")).actorType(ActorType.AGENT).build();

        TokenShape device = TokenShape.of(principal);

        assertThat(device.isPerson()).isFalse();
        assertThatThrownBy(device::tenantId).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aPersonPrincipal_namesItsTenantPersonAndRoles() {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").tenantId("tenant-a").roles(List.of("ADMIN"))
                .actorType(ActorType.ADMIN).build();

        TokenShape person = TokenShape.of(principal);

        assertThat(person.isPerson()).isTrue();
        assertThat(person.tenantId()).isEqualTo("tenant-a");
        assertThat(person.userId()).isEqualTo("user-1");
        assertThat(person.roles()).containsExactly("ADMIN");
    }

    @ParameterizedTest
    @MethodSource("personTokens")
    void of_personTokenAsBearer_refusedWhateverElseItClaims(Jwt personToken) {
        // setup
        Jwt token = personToken;

        // execution
        BadCredentialsException refusal = assertThrows(BadCredentialsException.class, () -> TokenShape.of(token));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo(NOT_AN_ACCESS_TOKEN);
    }

    private static Stream<Arguments> personTokens() {
        Jwt asIssued = personToken(List.of()).build();
        Jwt namingAStaffUser = personToken(List.of("ADMIN")).claim("userId", "u-1").build();
        Jwt namingADevice = personToken(List.of("AGENT")).build();
        return Stream.of(Arguments.of(asIssued), Arguments.of(namingAStaffUser), Arguments.of(namingADevice));
    }

    private static Jwt.Builder personToken(List<String> roles) {
        return token(roles)
                .claim(PersonTokenClaims.TOKEN_USE, PersonTokenClaims.CLIENT_PERSON)
                .claim(PersonTokenClaims.TENANT_ID, "t-1")
                .claim(PersonTokenClaims.MACHINE_ID, "machine-1")
                .claim(PersonTokenClaims.PERSON_ID, "profile-1")
                .claim(PersonTokenClaims.SESSION_ID, "session-1");
    }

    private static Jwt.Builder token(List<String> roles) {
        return Jwt.withTokenValue("token").header("alg", "none").subject("s").claim("roles", roles);
    }
}
