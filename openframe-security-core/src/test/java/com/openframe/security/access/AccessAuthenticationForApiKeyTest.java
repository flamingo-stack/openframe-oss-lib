package com.openframe.security.access;

import com.openframe.security.authentication.ActorType;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessAuthenticationForApiKeyTest {

    @Test
    void anAdminKey_actsAsItsOwnerWithTheKeysOwnAuthorities() {
        Access.WithRole key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());

        AccessAuthentication authentication = AccessAuthentication.forApiKey("u-1", "tenant-1", key);

        assertThat(authentication.getName()).isEqualTo("u-1");
        assertThat(authentication.getPrincipal().getTenantId()).isEqualTo("tenant-1");
        assertThat(authentication.getPrincipal().getRoles()).containsExactly(LegacyRoles.ADMIN);
        assertThat(authentication.getPrincipal().getActorType()).isEqualTo(ActorType.ADMIN);
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains(LegacyRoles.ADMIN, PrincipalType.API_KEY.authority(), Permissions.DEVICES_MANAGE)
                .doesNotContain(LegacyRoles.OWNER, PrincipalType.STAFF.authority());
    }

    @Test
    void aTechnicianKey_holdsNoLegacyRole() {
        Access.WithRole key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.allCustomers());

        AccessAuthentication authentication = AccessAuthentication.forApiKey("u-1", "tenant-1", key);

        assertThat(authentication.getPrincipal().getRoles()).isEmpty();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .doesNotContain(LegacyRoles.ADMIN);
    }

    @Test
    void aPersonsAccess_isNotAnApiKey() {
        assertThatThrownBy(() -> AccessAuthentication.forApiKey("u-1", "tenant-1", Access.staff(BuiltInRole.ADMIN)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
