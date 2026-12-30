package com.openframe.access;

import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenShapeTest {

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

    private static Jwt.Builder token(List<String> roles) {
        return Jwt.withTokenValue("token").header("alg", "none").subject("s").claim("roles", roles);
    }
}
