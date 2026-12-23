package com.openframe.security.access;

import com.openframe.security.authentication.ActorType;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessAuthenticationForApiKeyTest {

    @Test
    void anAdminKey_actsAsItsOwnerWithTheCataloguePermissionsOnly() {
        Access.WithRole key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());

        AccessAuthentication authentication = AccessAuthentication.forApiKey("u-1", "tenant-1", key);

        assertThat(authentication.getName()).isEqualTo("u-1");
        assertThat(authentication.getPrincipal().getTenantId()).isEqualTo("tenant-1");
        assertThat(authentication.getPrincipal().getRoles()).isEmpty();
        assertThat(authentication.getPrincipal().getActorType()).isEqualTo(ActorType.ADMIN);
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains(PrincipalType.API_KEY.authority(), Permissions.DEVICES_MANAGE, Permissions.SETTINGS_MANAGE)
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, PrincipalType.STAFF.authority(),
                        PrincipalType.MINGO.authority(), Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void aTechnicianKey_holdsNoLegacyRole() {
        Access.WithRole key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.allCustomers());

        AccessAuthentication authentication = AccessAuthentication.forApiKey("u-1", "tenant-1", key);

        assertThat(authentication.getPrincipal().getRoles()).isEmpty();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, PrincipalType.STAFF.authority());
    }

    @Test
    void anAdminKey_failsStaffOnlyThroughTheRoleHierarchy() {
        Access.WithRole key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());

        AccessAuthentication authentication = AccessAuthentication.forApiKey("u-1", "tenant-1", key);

        assertThat(AccessRoleHierarchy.create().getReachableGrantedAuthorities(authentication.getAuthorities()))
                .extracting(GrantedAuthority::getAuthority)
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, PrincipalType.STAFF.authority());
    }

    @Test
    void aPersonsAccess_isNotAnApiKey() {
        assertThatThrownBy(() -> AccessAuthentication.forApiKey("u-1", "tenant-1", Access.staff(BuiltInRole.ADMIN)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
