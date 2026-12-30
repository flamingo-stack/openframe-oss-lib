package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.GrantedAuthority;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MingoAccessTest {

    private static final String TENANT = "tenant-a";
    private static final String SUPER_TENANT = "flamingo";
    private static final String USER = "user-1";

    @Mock private AccessResolver resolver;

    @Test
    void modeOff_adminToken_actsAsMingoWithTodaysAdminAuthorities() {
        // execution
        AccessAuthentication authentication = MingoAccess.onTokenRoles()
                .authenticationFor(person(TENANT, "ADMIN"));

        // verifications
        assertThat(authentication.getAccess()).isEqualTo(mingo(BuiltInRole.ADMIN));
        assertThat(authorities(authentication))
                .contains("MINGO", "STAFF", "ADMIN", Permissions.DEVICES_MANAGE, Permissions.MINGO_MANAGE)
                .doesNotContain("OWNER", Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void modeOff_ownerToken_neverTransfersOwnershipOrHoldsTheLegacyOwner() {
        // execution
        AccessAuthentication authentication = MingoAccess.onTokenRoles()
                .authenticationFor(person(TENANT, "OWNER", "ADMIN"));

        // verifications
        assertThat(authentication.getAccess()).isEqualTo(mingo(BuiltInRole.OWNER));
        assertThat(authorities(authentication))
                .contains("MINGO", "STAFF", "ADMIN")
                .doesNotContain("OWNER", Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void modeShadow_answersWithTodaysRoleWithoutTheStore() {
        // setup
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.SHADOW, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        Access access = mingoAccess.authenticationFor(person(TENANT, "ADMIN")).getAccess();

        // verifications
        assertThat(access).isEqualTo(mingo(BuiltInRole.ADMIN));
        verifyNoInteractions(resolver);
    }

    @Test
    void modeOff_personWithoutARole_refused() {
        // setup
        MingoAccess mingoAccess = MingoAccess.onTokenRoles();
        AuthPrincipal person = person(TENANT);

        // execution & verifications
        assertThatThrownBy(() -> mingoAccess.authenticationFor(person))
                .isInstanceOf(InsufficientAuthenticationException.class);
    }

    @Test
    void enforce_resolvesThePersonsStoredRoleAsMingoOnEveryCall() {
        // setup
        Access.WithRole technician = MingoAccess.mingo(BuiltInRole.TECHNICIAN);
        when(resolver.resolveUser(PrincipalType.MINGO, TENANT, USER)).thenReturn(technician);
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.ENFORCE, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        AccessAuthentication authentication = mingoAccess.authenticationFor(person(TENANT, "ADMIN"));

        // verifications
        assertThat(authentication.getAccess()).isSameAs(technician);
        assertThat(authorities(authentication))
                .contains("MINGO", "STAFF", Permissions.TICKETS_MANAGE, Permissions.SETTINGS_VIEW)
                .doesNotContain("ADMIN", Permissions.SETTINGS_MANAGE, Permissions.BILLING_VIEW);
    }

    @Test
    void enforce_superTenantAdminNotInThisTenant_isMingoAsAdmin() {
        // setup
        when(resolver.resolveUser(PrincipalType.MINGO, SUPER_TENANT, USER)).thenThrow(new UnknownUserException(USER));
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.ENFORCE, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        Access access = mingoAccess.authenticationFor(person(SUPER_TENANT, "ADMIN")).getAccess();

        // verifications
        assertThat(access).isEqualTo(mingo(BuiltInRole.ADMIN));
    }

    @Test
    void preload_enforce_readsThePeopleAsMingo() {
        // setup
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.ENFORCE, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        mingoAccess.preload(TENANT, List.of(USER));

        // verifications
        verify(resolver).preloadUsers(PrincipalType.MINGO, TENANT, List.of(USER));
    }

    @Test
    void preload_shadow_readsNothing() {
        // setup
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.SHADOW, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        mingoAccess.preload(TENANT, List.of(USER));

        // verifications
        verifyNoInteractions(resolver);
    }

    @Test
    void preload_storeFailure_isUnavailable() {
        // setup
        List<String> people = List.of(USER);
        doThrow(new AccessLookupException("Access lookup failed", new IllegalStateException("down")))
                .when(resolver).preloadUsers(PrincipalType.MINGO, TENANT, people);
        MingoAccess mingoAccess = MingoAccess.onStore(AccessMode.ENFORCE, new TokenAccess(resolver, SUPER_TENANT));

        // execution & verifications
        assertThatThrownBy(() -> mingoAccess.preload(TENANT, people))
                .isInstanceOf(AccessUnavailableException.class)
                .hasMessageContaining("Access lookup failed");
    }

    @Test
    void device_staysTheDevice() {
        // setup
        AuthPrincipal device = AuthPrincipal.builder().id("client-1").machineId("machine-1")
                .roles(List.of("AGENT")).actorType(ActorType.AGENT).build();

        // execution
        AccessAuthentication authentication = MingoAccess.onTokenRoles().authenticationFor(device);

        // verifications
        assertThat(authentication.getAccess().type()).isEqualTo(PrincipalType.DEVICE);
        assertThat(authorities(authentication)).containsExactlyInAnyOrder("DEVICE", "AGENT");
    }

    @Test
    void nobodyAsked_runsAsTheSystemOnly() {
        // execution
        AccessAuthentication authentication = MingoAccess.onTokenRoles().authenticationFor(null);

        // verifications
        assertThat(authentication.getAccess()).isEqualTo(Access.system());
        assertThat(authorities(authentication)).containsExactly("SYSTEM");
    }

    @Test
    void anyMode_mingoNeverHoldsTheLegacyOwnerButKeepsAdmin() {
        // setup
        Access.WithRole owner = MingoAccess.mingo(BuiltInRole.OWNER);
        when(resolver.resolveUser(PrincipalType.MINGO, TENANT, USER)).thenReturn(owner);
        MingoAccess enforce = MingoAccess.onStore(AccessMode.ENFORCE, new TokenAccess(resolver, SUPER_TENANT));

        // execution
        Set<String> legacy = LegacyRoles.of(enforce.authenticationFor(person(TENANT, "OWNER", "ADMIN")).getAccess());

        // verifications
        assertThat(legacy).containsExactly(LegacyRoles.ADMIN);
    }

    @Test
    void enforceWithoutTheStore_failsAtConstruction() {
        // execution & verifications
        assertThatThrownBy(() -> MingoAccess.onStore(AccessMode.ENFORCE, null)).isInstanceOf(NullPointerException.class);
    }

    private static Access.WithRole mingo(BuiltInRole role) {
        return MingoAccess.mingo(role);
    }

    private static AuthPrincipal person(String tenantId, String... roles) {
        return AuthPrincipal.builder().id(USER).tenantId(tenantId).roles(List.of(roles)).actorType(ActorType.ADMIN)
                .build();
    }

    private static Set<String> authorities(AccessAuthentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }
}
