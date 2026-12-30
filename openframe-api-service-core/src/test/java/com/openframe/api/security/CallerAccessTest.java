package com.openframe.api.security;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;

import static com.openframe.api.security.AccessBeanFixtures.device;
import static com.openframe.api.security.AccessBeanFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;

/** The person behind every authentication the access layer knows, for "is this the caller themselves". */
class CallerAccessTest {

    private static final String USER = AccessBeanFixtures.CALLER;

    @Test
    void isCaller_personsToken_thatPerson() {
        assertThat(CallerAccess.isCaller(person("STAFF"), USER)).isTrue();
        assertThat(CallerAccess.isCaller(person("STAFF"), "someone-else")).isFalse();
    }

    @Test
    void isCaller_apiKey_itsOwner() {
        Access.WithRole keyAccess = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());
        Authentication key = AccessAuthentication.forApiKey(USER, "tenant-1", keyAccess);

        assertThat(CallerAccess.isCaller(key, USER)).isTrue();
        assertThat(CallerAccess.isCaller(key, "someone-else")).isFalse();
    }

    @Test
    void isCaller_mingoActingForAPerson_thatPerson() {
        Access.WithRole mingoAccess = new Access.WithRole(PrincipalType.MINGO, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());
        AuthPrincipal asker = AuthPrincipal.builder().id(USER).tenantId("tenant-1").roles(List.of("ADMIN"))
                .actorType(ActorType.ADMIN).build();
        Authentication mingo = new AccessAuthentication(asker, null, mingoAccess, LegacyRoles.of(mingoAccess));

        assertThat(CallerAccess.isCaller(mingo, USER)).isTrue();
    }

    @Test
    void isCaller_deviceOrNoPerson_never() {
        assertThat(CallerAccess.isCaller(device(), "machine-1")).isFalse();
        assertThat(CallerAccess.isCaller(new TestingAuthenticationToken(USER, null), USER)).isFalse();
        assertThat(CallerAccess.isCaller(null, USER)).isFalse();
    }
}
