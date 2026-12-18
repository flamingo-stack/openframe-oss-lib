package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The annotations against real method security, with the beans {@link AccessSecurityConfiguration} declares.
 */
@SpringJUnitConfig(AccessAnnotationsTest.Config.class)
class AccessAnnotationsTest {

    @Configuration
    @EnableMethodSecurity
    @Import(AccessSecurityConfiguration.class)
    static class Config {
        @Bean
        DeviceOperations deviceOperations() {
            return new DeviceOperations();
        }

        @Bean
        TicketOperations ticketOperations() {
            return new TicketOperations();
        }
    }

    public static class DeviceOperations {

        @RequiresPermission(Permissions.DEVICES_VIEW)
        public String list() {
            return "devices";
        }

        @RequiresPermission(Permissions.DEVICES_MANAGE)
        public String reboot() {
            return "rebooted";
        }

        @RequiresPermission(Permissions.OWNERSHIP_TRANSFER)
        public String transferOwnership() {
            return "transferred";
        }

        @StaffOnly
        public String notifications() {
            return "notifications";
        }

        @DeviceOnly
        public String heartbeat() {
            return "ok";
        }

        @AccessExempt(reason = "own profile")
        public String me() {
            return "me";
        }

        @StaffOrDevice
        public String ownNotifications() {
            return "own notifications";
        }

        @PublicOperation(reason = "health check")
        public String health() {
            return "OK";
        }
    }

    /** A class-level permission that one method narrows. */
    @RequiresPermission(Permissions.TICKETS_VIEW)
    public static class TicketOperations {

        public String list() {
            return "tickets";
        }

        @RequiresPermission(Permissions.TICKETS_MANAGE)
        public String close() {
            return "closed";
        }
    }

    @Autowired
    DeviceOperations operations;

    @Autowired
    TicketOperations tickets;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void manageCoversViewThroughTheHierarchy() {
        signIn(Access.staff(BuiltInRole.TECHNICIAN));

        assertThat(operations.list()).isEqualTo("devices");
        assertThat(operations.reboot()).isEqualTo("rebooted");
        assertThat(operations.notifications()).isEqualTo("notifications");
    }

    @Test
    void viewDoesNotCoverManage() {
        signIn(Access.staff(BuiltInRole.READ_ONLY));

        assertThat(operations.list()).isEqualTo("devices");
        assertThatThrownBy(operations::reboot).isInstanceOf(AuthorizationDeniedException.class);
    }

    @Test
    void aRoleWithoutTheAreaIsRefused() {
        signIn(new Access.WithRole(PrincipalType.STAFF, "6753a1f0c2b4e8a9d1f0e2c3", AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE)),
                CustomerScope.allCustomers()));

        assertThatThrownBy(operations::list).isInstanceOf(AuthorizationDeniedException.class);
        assertThat(operations.me()).isEqualTo("me");
    }

    @Test
    void onlyTheOwnerTransfersOwnership() {
        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThatThrownBy(operations::transferOwnership).isInstanceOf(AuthorizationDeniedException.class);

        signIn(Access.staff(BuiltInRole.OWNER));
        assertThat(operations.transferOwnership()).isEqualTo("transferred");
    }

    @Test
    void devicesAndStaffAreKeptApart() {
        signIn(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of("org-a"))));
        assertThat(operations.heartbeat()).isEqualTo("ok");
        assertThatThrownBy(operations::notifications).isInstanceOf(AuthorizationDeniedException.class);
        assertThatThrownBy(operations::list).isInstanceOf(AuthorizationDeniedException.class);

        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThatThrownBy(operations::heartbeat).isInstanceOf(AuthorizationDeniedException.class);
    }

    @Test
    void anAdminRoleKey_isNoStaffMember_butHoldsItsPermissions() {
        Access key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());
        SecurityContextHolder.getContext().setAuthentication(new AccessJwtAuthentication(
                new JwtAuthenticationToken(Jwt.withTokenValue("token").header("alg", "none").subject("key-1")
                        .claim("roles", List.of("ADMIN", "OWNER")).build(),
                        AuthorityUtils.createAuthorityList("ADMIN", "OWNER")), key));

        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting(GrantedAuthority::getAuthority).doesNotContain("ADMIN", "OWNER", "STAFF");
        assertThatThrownBy(operations::notifications).isInstanceOf(AuthorizationDeniedException.class);
        assertThatThrownBy(operations::ownNotifications).isInstanceOf(AuthorizationDeniedException.class);
        assertThat(operations.reboot()).isEqualTo("rebooted");
        assertThat(operations.me()).isEqualTo("me");
    }

    @Test
    void staffOrDevice_admitsPeopleAndDevices_butNotKeysOrSystemJobs() {
        signIn(Access.staff(BuiltInRole.READ_ONLY));
        assertThat(operations.ownNotifications()).isEqualTo("own notifications");

        signIn(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of("org-a"))));
        assertThat(operations.ownNotifications()).isEqualTo("own notifications");

        signIn(new Access.WithRole(PrincipalType.API_KEY, "READ_ONLY", BuiltInRole.READ_ONLY.getTemplateLevels(),
                CustomerScope.allCustomers()));
        assertThatThrownBy(operations::ownNotifications).isInstanceOf(AuthorizationDeniedException.class);

        signIn(Access.system());
        assertThatThrownBy(operations::ownNotifications).isInstanceOf(AuthorizationDeniedException.class);
    }

    @Test
    void publicOperation_admitsEveryone_evenWithoutAnAuthentication() {
        assertThat(operations.health()).isEqualTo("OK");

        signIn(Access.system());
        assertThat(operations.health()).isEqualTo("OK");
    }

    @Test
    void modeOff_anAdminTokenPassesEveryAnnotationButOwnershipAndDevice() {
        signInWithClaim("ADMIN");

        assertThat(operations.list()).isEqualTo("devices");
        assertThat(operations.reboot()).isEqualTo("rebooted");
        assertThat(operations.notifications()).isEqualTo("notifications");
        assertThat(operations.ownNotifications()).isEqualTo("own notifications");
        assertThat(operations.me()).isEqualTo("me");
        assertThat(tickets.close()).isEqualTo("closed");
        assertThatThrownBy(operations::transferOwnership).isInstanceOf(AuthorizationDeniedException.class);
        assertThatThrownBy(operations::heartbeat).isInstanceOf(AuthorizationDeniedException.class);
    }

    @Test
    void modeOff_anOwnerTokenAlsoTransfersOwnership() {
        signInWithClaim("ADMIN", "OWNER");

        assertThat(operations.transferOwnership()).isEqualTo("transferred");
        assertThat(operations.reboot()).isEqualTo("rebooted");
    }

    @Test
    void modeOff_anAgentTokenPassesDeviceOperationsOnly() {
        signInWithClaim("AGENT");

        assertThat(operations.heartbeat()).isEqualTo("ok");
        assertThat(operations.ownNotifications()).isEqualTo("own notifications");
        assertThatThrownBy(operations::list).isInstanceOf(AuthorizationDeniedException.class);
        assertThatThrownBy(operations::notifications).isInstanceOf(AuthorizationDeniedException.class);
        assertThatThrownBy(operations::me).isInstanceOf(AuthorizationDeniedException.class);
    }

    /** A token as the converter builds it with the mode off: its {@code roles} claim as bare authorities. */
    private static void signInWithClaim(String... roles) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("user-1")
                .claim("roles", List.of(roles)).build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(roles)));
    }

    private static void signIn(Access access) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").tenantId("tenant-1").build();
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    @Test
    void aMethodPermissionOverridesTheClassPermission() {
        signIn(Access.staff(BuiltInRole.READ_ONLY));
        assertThat(tickets.list()).isEqualTo("tickets");
        assertThatThrownBy(tickets::close).isInstanceOf(AuthorizationDeniedException.class);

        signIn(Access.staff(BuiltInRole.TECHNICIAN));
        assertThat(tickets.close()).isEqualTo("closed");
    }

    @Test
    void accessExemptAdmitsPeopleAndKeysButNotDevicesOrSystemJobs() {
        signIn(Access.staff(BuiltInRole.READ_ONLY));
        assertThat(operations.me()).isEqualTo("me");

        signIn(new Access.WithRole(PrincipalType.API_KEY, "READ_ONLY", BuiltInRole.READ_ONLY.getTemplateLevels(),
                CustomerScope.of(Set.of("org-a"))));
        assertThat(operations.me()).isEqualTo("me");

        signIn(Access.withoutRole(PrincipalType.FAE, CustomerScope.of(Set.of("org-a"))));
        assertThatThrownBy(operations::me).isInstanceOf(AuthorizationDeniedException.class);

        signIn(Access.system());
        assertThatThrownBy(operations::me).isInstanceOf(AuthorizationDeniedException.class);
    }
}
