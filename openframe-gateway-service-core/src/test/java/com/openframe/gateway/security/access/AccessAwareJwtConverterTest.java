package com.openframe.gateway.security.access;

import com.openframe.access.AccessRefusedException;
import com.openframe.access.UnknownUserException;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.gateway.security.GatewaySecurityConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;

import static com.openframe.gateway.security.access.Tokens.TENANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessAwareJwtConverterTest {

    private final ReactiveJwtAuthenticationConverter legacy = new GatewaySecurityConfig().reactiveJwtAuthenticationConverter();

    @Mock private ReactiveTokenAccess tokenAccess;

    @Test
    void enforce_anAdminKeepsTheGatewayRolesAndGetsTheCatalogue() {
        when(tokenAccess.resolve(any(Jwt.class))).thenReturn(Mono.just(Access.staff(BuiltInRole.ADMIN)));

        AbstractAuthenticationToken admin = convert(AccessMode.ENFORCE, Tokens.person(TENANT, "ADMIN"));

        assertThat(admin).isInstanceOf(AccessJwtAuthentication.class);
        assertThat(admin.getName()).isEqualTo("person@example.com");
        assertThat(names(admin)).contains("ROLE_ADMIN", "SCOPE_openid", Permissions.DEVICES_MANAGE,
                        PrincipalType.STAFF.authority())
                .doesNotContain("ROLE_OWNER", Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void enforce_theOwnerIsOwner() {
        when(tokenAccess.resolve(any(Jwt.class))).thenReturn(Mono.just(Access.staff(BuiltInRole.OWNER)));

        assertThat(names(convert(AccessMode.ENFORCE, Tokens.person(TENANT, "OWNER", "ADMIN"))))
                .contains("ROLE_ADMIN", "ROLE_OWNER", Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void enforce_aTechnicianWhoseTokenSaysAdmin_isNotAdmin() {
        when(tokenAccess.resolve(any(Jwt.class))).thenReturn(Mono.just(Access.staff(BuiltInRole.TECHNICIAN)));

        assertThat(names(convert(AccessMode.ENFORCE, Tokens.person(TENANT, "ADMIN", "OWNER"))))
                .doesNotContain("ROLE_ADMIN", "ROLE_OWNER")
                .contains(Permissions.REMOTE_SESSIONS_MANAGE, "SCOPE_openid");
    }

    @Test
    void enforce_aDeviceIsAgent() {
        when(tokenAccess.resolve(any(Jwt.class)))
                .thenReturn(Mono.just(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()))));

        assertThat(names(convert(AccessMode.ENFORCE, Tokens.device())))
                .contains("ROLE_AGENT", PrincipalType.DEVICE.authority())
                .doesNotContain("ROLE_ADMIN");
    }

    @Test
    void enforce_aRefusalOrAnOutageFailsTheAuthentication() {
        when(tokenAccess.resolve(any(Jwt.class)))
                .thenReturn(Mono.error(new BadCredentialsException("refused")))
                .thenReturn(Mono.error(new AccessUnavailableException("down", new IllegalStateException())));
        AccessAwareJwtConverter converter = new AccessAwareJwtConverter(legacy, AccessMode.ENFORCE, tokenAccess);

        StepVerifier.create(converter.convert(Tokens.person(TENANT, "ADMIN")))
                .expectError(BadCredentialsException.class).verify();
        StepVerifier.create(converter.convert(Tokens.person(TENANT, "ADMIN")))
                .expectError(AccessUnavailableException.class).verify();
    }

    @Test
    void shadow_answersWithTodaysTokenWhateverTheResolverSays() {
        Jwt jwt = Tokens.person(TENANT, "ADMIN");
        Set<String> today = names(legacy.convert(jwt).block());
        when(tokenAccess.resolve(any(Jwt.class)))
                .thenReturn(Mono.just(Access.staff(BuiltInRole.TECHNICIAN)))
                .thenReturn(Mono.error(new BadCredentialsException("refused")))
                .thenReturn(Mono.error(new AccessUnavailableException("down", new IllegalStateException())))
                .thenReturn(Mono.error(new IllegalStateException("bug")));

        for (int call = 0; call < 4; call++) {
            AbstractAuthenticationToken token = convert(AccessMode.SHADOW, jwt);
            assertThat(token).isNotInstanceOf(AccessJwtAuthentication.class);
            assertThat(names(token)).isEqualTo(today).contains("ROLE_ADMIN");
        }
    }

    @Test
    void shadow_aResolutionThatHangs_answersWithTodaysTokenAfterTheTimeout() {
        Jwt jwt = Tokens.person(TENANT, "ADMIN");
        Set<String> today = names(legacy.convert(jwt).block());
        when(tokenAccess.resolve(any(Jwt.class))).thenReturn(Mono.never());
        AccessAwareJwtConverter converter = new AccessAwareJwtConverter(legacy, AccessMode.SHADOW, tokenAccess);

        StepVerifier.withVirtualTime(() -> converter.convert(jwt))
                .expectSubscription()
                .expectNoEvent(AccessAwareJwtConverter.SHADOW_TIMEOUT.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .assertNext(token -> assertThat(names(token)).isEqualTo(today))
                .expectComplete()
                .verify(Duration.ofSeconds(5));
    }

    @Test
    void shadow_aSlowResolutionWithinTheTimeout_stillComparesAndAnswersWithTodaysToken() {
        Jwt jwt = Tokens.person(TENANT, "ADMIN");
        Set<String> today = names(legacy.convert(jwt).block());
        when(tokenAccess.resolve(any(Jwt.class)))
                .thenReturn(Mono.just((Access) Access.staff(BuiltInRole.ADMIN)).delayElement(Duration.ofMillis(100)));
        AccessAwareJwtConverter converter = new AccessAwareJwtConverter(legacy, AccessMode.SHADOW, tokenAccess);

        StepVerifier.withVirtualTime(() -> converter.convert(jwt))
                .expectSubscription()
                .thenAwait(Duration.ofMillis(100))
                .assertNext(token -> assertThat(names(token)).isEqualTo(today))
                .verifyComplete();
    }

    @Test
    void enforce_hasNoShadowTimeout_aSlowResolutionStillDecides() {
        when(tokenAccess.resolve(any(Jwt.class)))
                .thenReturn(Mono.just((Access) Access.staff(BuiltInRole.TECHNICIAN)).delayElement(Duration.ofSeconds(2)));
        AccessAwareJwtConverter converter = new AccessAwareJwtConverter(legacy, AccessMode.ENFORCE, tokenAccess);

        StepVerifier.withVirtualTime(() -> converter.convert(Tokens.person(TENANT, "ADMIN")))
                .expectSubscription()
                .thenAwait(Duration.ofSeconds(2))
                .assertNext(token -> assertThat(names(token)).doesNotContain("ROLE_ADMIN"))
                .verifyComplete();
    }

    @Test
    void off_isNeverThisConverter() {
        assertThatThrownBy(() -> new AccessAwareJwtConverter(legacy, AccessMode.OFF, tokenAccess))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void convert_userNotFoundInTheTenant_refusesTheTokenWithThatReason() {
        // setup
        Jwt jwt = Tokens.person(TENANT, "ADMIN");
        when(tokenAccess.resolve(jwt)).thenReturn(Mono.error(new UnknownUserException("user-1")));

        // execution
        Mono<AbstractAuthenticationToken> converted =
                new AccessAwareJwtConverter(legacy, AccessMode.ENFORCE, tokenAccess).convert(jwt);

        // verifications
        expectRefusal(converted, jwt, "The user does not exist in this tenant");
    }

    @Test
    void convert_userNotActive_refusesTheTokenWithThatReason() {
        // setup
        Jwt jwt = Tokens.person(TENANT, "ADMIN");
        when(tokenAccess.resolve(jwt)).thenReturn(Mono.error(new AccessRefusedException("user is not active: user-1")));

        // execution
        Mono<AbstractAuthenticationToken> converted =
                new AccessAwareJwtConverter(legacy, AccessMode.ENFORCE, tokenAccess).convert(jwt);

        // verifications
        expectRefusal(converted, jwt, "The user is not active");
    }

    private static void expectRefusal(Mono<AbstractAuthenticationToken> converted, Jwt jwt, String reason) {
        StepVerifier.create(converted)
                .expectErrorSatisfies(error -> assertThat(error)
                        .asInstanceOf(type(UserAccessRefusedException.class))
                        .returns(jwt, UserAccessRefusedException::getToken)
                        .returns(reason, UserAccessRefusedException::getRefusalReason))
                .verify();
    }

    private AbstractAuthenticationToken convert(AccessMode mode, Jwt jwt) {
        return new AccessAwareJwtConverter(legacy, mode, tokenAccess).convert(jwt).block();
    }

    private static Set<String> names(AbstractAuthenticationToken token) {
        return token.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
