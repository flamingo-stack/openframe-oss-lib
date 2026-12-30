package com.openframe.notification.spec;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

class AudienceResolverTest {

    private UserRepository userRepository;
    private AudienceResolver resolver;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        resolver = new AudienceResolver(userRepository);
    }

    @Test
    @DisplayName("An explicit declaration resolves without touching the user store")
    void explicit_ids_pass_through() {
        Audience declared = Audience.users("u-1").andMachines("m-1");

        Recipients recipients = resolver.resolve(declared);

        assertThat(recipients.getUsers()).containsExactly("u-1");
        assertThat(recipients.getMachines()).containsExactly("m-1");
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("The customers an audience is about travel with its recipients, so their rows can name them; none for an audience about no customer")
    void customers_travel_with_the_recipients() {
        assertThat(resolver.resolve(Audience.users("u-1").forCustomers(Set.of("org-a", "org-b"))).getCustomers())
                .containsExactlyInAnyOrder("org-a", "org-b");
        assertThat(resolver.resolve(Audience.users("u-1")).getCustomers()).isEmpty();
    }

    @Test
    @DisplayName("The allActiveAdmins marker materializes to the current active admins")
    void marker_resolves_to_active_admins() {
        stubActiveAdmins("admin-1", "admin-2");

        Recipients recipients = resolver.resolve(Audience.allActiveAdmins());

        assertThat(recipients.getUsers()).containsExactlyInAnyOrder("admin-1", "admin-2");
    }

    @Test
    @DisplayName("allActive(OWNER) asks the user store for OWNER only — an admin is never an owner by proxy")
    void owner_marker_resolves_to_active_owners_only() {
        List<UserRole> ownerRole = List.of(UserRole.OWNER);
        List<User> owners = List.of(user("owner-1"));
        when(userRepository.findByRolesInAndStatus(ownerRole, UserStatus.ACTIVE)).thenReturn(owners);

        Recipients recipients = resolver.resolve(Audience.allActive(UserRole.OWNER).except("owner-2"));

        assertThat(recipients.getUsers()).containsExactly("owner-1");
        verify(userRepository).findByRolesInAndStatus(ownerRole, UserStatus.ACTIVE);
    }

    @Test
    @DisplayName("allActiveAdmins is every staff member: ADMIN and OWNER holders and everyone with a role assignment")
    void admins_marker_asks_for_admins_and_owners() {
        stubActiveAdmins("admin-1");

        resolver.resolve(Audience.allActiveAdmins());

        verify(userRepository).findStaffByLegacyRolesInOrAssignedAndStatus(List.of(UserRole.ADMIN, UserRole.OWNER),
                UserStatus.ACTIVE);
    }

    /** A role added to UserRole without a resolvable audience fails here, not in production. */
    @ParameterizedTest
    @EnumSource(UserRole.class)
    @DisplayName("Every UserRole resolves through allActive(role)")
    void every_role_has_an_audience(UserRole role) {
        List<UserRole> granted = List.copyOf(UserRole.grantedFor(Set.of(role)));
        List<User> holders = List.of(user("u-" + role));
        when(userRepository.findByRolesInAndStatus(granted, UserStatus.ACTIVE)).thenReturn(holders);
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(granted, UserStatus.ACTIVE)).thenReturn(holders);

        Recipients recipients = resolver.resolve(Audience.allActive(role));

        assertThat(granted).contains(role);
        assertThat(recipients.getUsers()).containsExactly("u-" + role);
    }

    @Test
    @DisplayName("except() cuts both the explicit ids and the resolved admins — the actor never notifies themself")
    void exclusions_apply_to_resolved_admins() {
        stubActiveAdmins("admin-1", "actor");
        Audience declared = Audience.allActiveAdmins().andUsers(List.of("u-1")).except("actor").except("u-1");

        Recipients recipients = resolver.resolve(declared);

        assertThat(recipients.getUsers()).containsExactly("admin-1");
    }

    @Test
    @DisplayName("A declaration that resolves to nobody yields empty recipients — the pipeline skips")
    void empty_resolution() {
        stubActiveAdmins("actor");

        Recipients recipients = resolver.resolve(Audience.allActiveAdmins().except("actor"));

        assertThat(recipients.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("A role broadcast skips people limited to some customers but keeps every-customer people and named users")
    void marker_skips_people_limited_to_some_customers() {
        User everyCustomer = user("admin-1");
        User limited = user("tech-a");
        when(limited.getAccess()).thenReturn(AccessAssignment.builder().roleId("TECHNICIAN")
                .scope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-a")).build())
                .build());
        User lockedAdmin = user("admin-a");
        when(lockedAdmin.getAccess()).thenReturn(AccessAssignment.builder().roleId("ADMIN")
                .scope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-a")).build())
                .build());
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any())).thenReturn(List.of(everyCustomer, limited, lockedAdmin));

        Recipients recipients = resolver.resolve(Audience.allActiveAdmins().andUsers(List.of("tech-a")));

        assertThat(recipients.getUsers()).containsExactlyInAnyOrder("admin-1", "admin-a", "tech-a");
        assertThat(resolver.resolve(Audience.allActiveAdmins()).getUsers()).containsExactlyInAnyOrder("admin-1", "admin-a");
    }

    @Test
    @DisplayName("A broadcast about customer A reaches A's technician and every-customer people, not B's technician")
    void customerBroadcast_reachesPeopleWhoseScopeHoldsThatCustomer() {
        User everyCustomer = user("admin-1");
        User techA = limitedTo("tech-a", "org-a");
        User techB = limitedTo("tech-b", "org-b");
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any())).thenReturn(List.of(everyCustomer, techA, techB));

        assertThat(resolver.resolve(Audience.allActiveAdmins().forCustomer("org-a")).getUsers())
                .containsExactlyInAnyOrder("admin-1", "tech-a");
        assertThat(resolver.resolve(Audience.allActiveAdmins().forCustomers(List.of("org-a", "org-b")).except("admin-1"))
                .getUsers()).containsExactlyInAnyOrder("tech-a", "tech-b");
        // no customer found: only people with every customer
        assertThat(resolver.resolve(Audience.allActiveAdmins().forCustomer(null)).getUsers()).containsExactly("admin-1");
    }

    @Test
    @DisplayName("A broadcast that ignores customers reaches every active admin, limited or not")
    void customerFreeBroadcast_reachesEveryone() {
        User everyCustomer = user("admin-1");
        User techA = limitedTo("tech-a", "org-a");
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any())).thenReturn(List.of(everyCustomer, techA));

        assertThat(resolver.resolve(Audience.allActiveAdminsWhateverTheirCustomers()).getUsers())
                .containsExactlyInAnyOrder("admin-1", "tech-a");
    }

    @Test
    @DisplayName("Enforce: a named person limited to customer A gets nothing about customer B's ticket; A's own and every-customer people do")
    void namedPerson_aboutAnotherCustomer_isDropped() {
        User techA = limitedTo("tech-a", "org-a");
        User admin = user("admin-1");
        when(userRepository.findAllById(any())).thenReturn(List.of(techA, admin));

        assertThat(resolver.resolve(Audience.users("tech-a", "admin-1").forCustomer("org-b")).getUsers())
                .containsExactly("admin-1");
        assertThat(resolver.resolve(Audience.users("tech-a", "admin-1").forCustomer("org-a")).getUsers())
                .containsExactlyInAnyOrder("tech-a", "admin-1");
    }

    @Test
    @DisplayName("Enforce: a named person is kept for an audience about no customer (their own ticket without a customer) and when no person is stored")
    void namedPerson_noCustomerOrUnknown_isKept() {
        when(userRepository.findAllById(any())).thenReturn(List.of());

        assertThat(resolver.resolve(Audience.users("tech-a").forCustomer(null)).getUsers()).containsExactly("tech-a");
        assertThat(resolver.resolve(Audience.users("ghost").forCustomer("org-b")).getUsers()).containsExactly("ghost");
        verify(userRepository).findAllById(Set.of("ghost"));
    }

    @Test
    @DisplayName("Off and shadow: a named person limited to customer A still gets customer B's ticket, as today, without a user lookup")
    void namedPerson_offAndShadow_unchanged() {
        for (String mode : List.of("off", "shadow")) {
            AudienceResolver today = new AudienceResolver(userRepository, mode);
            assertThat(today.resolve(Audience.users("tech-a").forCustomer("org-b")).getUsers()).containsExactly("tech-a");
        }
        verifyNoInteractions(userRepository);
    }

    /** A Technician as the roles phase stores them: no legacy roles, a TECHNICIAN assignment with named customers. */
    private static User limitedTo(String id, String... organizationIds) {
        User user = user(id);
        when(user.getRoles()).thenReturn(List.of());
        when(user.getAccess()).thenReturn(AccessAssignment.builder().roleId("TECHNICIAN")
                .scope(ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of(organizationIds)).build())
                .build());
        return user;
    }

    @Test
    @DisplayName("Off and shadow keep today's recipients: the legacy-role holders, a limited legacy Admin included")
    void rolesAndCustomerScope_onlyInEnforce() {
        User adminA = limitedTo("admin-a", "org-a");
        when(userRepository.findByRolesInAndStatus(anyList(), any())).thenReturn(List.of(adminA));

        for (String mode : List.of("off", "shadow")) {
            AudienceResolver today = new AudienceResolver(userRepository, mode);
            assertThat(today.resolve(Audience.allActiveAdmins()).getUsers()).containsExactly("admin-a");
        }
        verify(userRepository, never()).findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any());
    }

    @Test
    @DisplayName("Enforce: the Admin marker reaches role holders without a legacy role, within their customers")
    void enforce_roleHoldersWithinTheirCustomers() {
        User techA = limitedTo("tech-a", "org-a");
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any())).thenReturn(List.of(techA));

        assertThat(resolver.resolve(Audience.allActiveAdmins()).getUsers()).isEmpty();
        assertThat(resolver.resolve(Audience.allActiveAdmins().forCustomer("org-a")).getUsers()).containsExactly("tech-a");
    }

    private void stubActiveAdmins(String... ids) {
        List<User> admins = java.util.Arrays.stream(ids).map(AudienceResolverTest::user).toList();
        when(userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(anyList(), any())).thenReturn(admins);
    }

    private static User user(String id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }
}
