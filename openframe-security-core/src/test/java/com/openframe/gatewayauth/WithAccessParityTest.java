package com.openframe.gatewayauth;

import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.TokenAccessResolver;
import com.openframe.security.access.test.WithAccess;
import com.openframe.security.access.test.WithAccessSecurityContextFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code @WithAccess} gives a test exactly the authorities the enforce-mode converter gives the same caller. */
class WithAccessParityTest {

    @ParameterizedTest
    @EnumSource(BuiltInRole.class)
    void aPerson_hasTheConvertersAuthorities(BuiltInRole role) {
        WithAccess annotation = withAccess(role.getId(), PrincipalType.STAFF);

        assertThat(authorities(fromAnnotation(annotation))).isEqualTo(authorities(fromConverter(annotation)));
    }

    @Test
    void mingo_hasTheConvertersAuthorities() {
        WithAccess annotation = withAccess("TECHNICIAN", PrincipalType.MINGO);

        assertThat(authorities(fromAnnotation(annotation))).isEqualTo(authorities(fromConverter(annotation)));
    }

    @Test
    void aDevice_hasTheConvertersAuthorities() {
        WithAccess annotation = withAccess("ADMIN", PrincipalType.DEVICE);

        assertThat(authorities(fromAnnotation(annotation)))
                .isEqualTo(authorities(fromConverter(annotation)))
                .contains(LegacyRoles.AGENT, PrincipalType.DEVICE.authority(), "SCOPE_openid")
                .doesNotContain(LegacyRoles.ADMIN, PrincipalType.STAFF.authority());
    }

    @Test
    void theOwner_holdsOwnershipTransferAndTheLegacyRoles() {
        Set<String> owner = authorities(fromAnnotation(withAccess("OWNER", PrincipalType.STAFF)));

        assertThat(owner).contains(LegacyRoles.ADMIN, LegacyRoles.OWNER, Permissions.OWNERSHIP_TRANSFER,
                Permissions.BILLING_MANAGE);
    }

    @Test
    void aTechnician_holdsNoLegacyRole() {
        Set<String> technician = authorities(fromAnnotation(withAccess("TECHNICIAN", PrincipalType.STAFF)));

        assertThat(technician).contains(Permissions.DEVICES_MANAGE, PrincipalType.STAFF.authority())
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, Permissions.BILLING_VIEW);
    }

    @Test
    void anApiKey_isTheExternalApisAuthentication() {
        Authentication key = fromAnnotation(withAccess("ADMIN", PrincipalType.API_KEY));

        assertThat(key).isInstanceOf(AccessAuthentication.class);
        assertThat(key.getName()).isEqualTo("user-1");
        assertThat(authorities(key)).contains(PrincipalType.API_KEY.authority(), Permissions.DEVICES_MANAGE)
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, PrincipalType.STAFF.authority(),
                        Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void anApiKeyHoldingOwner_isRejectedLikeTheResolverWould() {
        assertThatThrownBy(() -> fromAnnotation(withAccess("OWNER", PrincipalType.API_KEY)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCustomRoleId_isRejected() {
        assertThatThrownBy(() -> fromAnnotation(withAccess("64f0c0ffee", PrincipalType.STAFF)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a built-in role");
    }

    private static Authentication fromAnnotation(WithAccess annotation) {
        return WithAccessSecurityContextFactory.authentication(annotation);
    }

    /** The same token through {@code GatewayAuthSecurityConfig}'s enforce converter, resolving to the same access. */
    private static AbstractAuthenticationToken fromConverter(WithAccess annotation) {
        AccessJwtAuthentication expected = (AccessJwtAuthentication) fromAnnotation(annotation);
        Jwt jwt = expected.getToken();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("tokenAccessResolver", (TokenAccessResolver) token -> expected.getAccess());
        Converter<Jwt, AbstractAuthenticationToken> converter = GatewayAuthSecurityConfig.authenticationConverter(
                AccessMode.ENFORCE, beans.getBeanProvider(TokenAccessResolver.class));
        return converter.convert(jwt);
    }

    private static Set<String> authorities(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    static WithAccess withAccess(String role, PrincipalType type, String... customers) {
        return new WithAccess() {
            @Override
            public String role() {
                return role;
            }

            @Override
            public String[] customers() {
                return customers;
            }

            @Override
            public PrincipalType type() {
                return type;
            }

            @Override
            public String userId() {
                return "user-1";
            }

            @Override
            public String tenantId() {
                return "tenant-1";
            }

            @Override
            public Class<? extends Annotation> annotationType() {
                return WithAccess.class;
            }
        };
    }

    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"OWNER", "ADMIN"})
    void customersForOwnerOrAdmin_failWithAMessageSayingWhy(BuiltInRole role) {
        assertThatThrownBy(() -> fromAnnotation(withAccess(role.getId(), PrincipalType.STAFF, "org-1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("always has every customer")
                .hasMessageContaining("TECHNICIAN or READ_ONLY");
    }

    @Test
    void theDefaultAdminWithoutCustomers_hasEveryCustomer() {
        AccessJwtAuthentication admin = (AccessJwtAuthentication) fromAnnotation(withAccess("ADMIN", PrincipalType.STAFF));

        assertThat(admin.getAccess().scope().all()).isTrue();
    }

    @Test
    void customers_scopeTheAccess() {
        AccessJwtAuthentication scoped =
                (AccessJwtAuthentication) fromAnnotation(withAccess("TECHNICIAN", PrincipalType.STAFF, "org-1"));

        assertThat(scoped.getAccess().scope().all()).isFalse();
        assertThat(scoped.getAccess().scope().organizationIds()).isEqualTo(Set.of("org-1"));
        assertThat(List.of(scoped.getAccess().scope().includes("org-2"))).containsExactly(false);
    }
}
