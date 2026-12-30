package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.TicketFilterOption;
import com.openframe.api.dto.ticket.TicketFilters;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.HasAccess;
import com.openframe.security.access.Permissions;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The assignee options of the ticket filters: in enforce every colleague only with View on Users and roles. */
@ExtendWith(MockitoExtension.class)
class TicketFilterServiceTest {

    private static final String TENANT = "tenant-1";
    private static final AuthPrincipal CALLER = AuthPrincipal.builder()
            .id("me").tenantId(TENANT).actorType(ActorType.ADMIN).build();

    @Mock private TicketTagService ticketTagService;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private TicketStatusService ticketStatusService;

    private TicketFilterService service;

    @BeforeEach
    void setUp() {
        service = new TicketFilterService(ticketTagService, organizationRepository, userRepository,
                ticketStatusService);
        lenient().when(ticketTagService.getTags()).thenReturn(List.of());
        lenient().when(organizationRepository.findAll()).thenReturn(List.of());
        lenient().when(ticketStatusService.list()).thenReturn(List.of());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void withoutViewOnUsersAndRolesListsOnlyTheCaller() {
        signInWithAccess(Permissions.TICKETS_VIEW);
        when(userRepository.findByTenantIdAndId(TENANT, "me")).thenReturn(Optional.of(user("me", "Me", "Myself")));

        assertThat(assigneeValues()).containsExactly("me");
        verify(userRepository, never()).findAll();
    }

    @Test
    void withoutViewOnUsersAndRolesAndNoCallerRecordListsNobody() {
        signInWithAccess(Permissions.TICKETS_VIEW);
        when(userRepository.findByTenantIdAndId(TENANT, "me")).thenReturn(Optional.empty());

        assertThat(assigneeValues()).isEmpty();
        verify(userRepository, never()).findAll();
    }

    @Test
    void withViewOnUsersAndRolesListsEveryColleague() {
        signInWithAccess(Permissions.TICKETS_VIEW, Permissions.USERS_AND_ROLES_VIEW);
        when(userRepository.findAll()).thenReturn(List.of(user("me", "Me", "Myself"), user("u-2", "Ann", "Lee")));

        assertThat(assigneeValues()).containsExactly("me", "u-2");
    }

    @Test
    void legacyTokenOutsideEnforceListsEveryColleagueAsBefore() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("me", null, AuthorityUtils.createAuthorityList("ADMIN")));
        when(userRepository.findAll()).thenReturn(List.of(user("me", "Me", "Myself"), user("u-2", "Ann", "Lee")));

        TicketFilters filters = service.getFilters(CALLER, null).join();

        assertThat(filters.getAssigneeIds()).extracting(TicketFilterOption::getLabel).containsExactly("Me Myself", "Ann Lee");
    }

    @Test
    void noAuthenticationOutsideEnforceListsEveryColleagueAsBefore() {
        when(userRepository.findAll()).thenReturn(List.of(user("me", "Me", "Myself"), user("u-2", "Ann", "Lee")));

        assertThat(assigneeValues()).containsExactly("me", "u-2");
    }

    private List<String> assigneeValues() {
        return service.getFilters(CALLER, null).join().getAssigneeIds().stream()
                .map(TicketFilterOption::getValue).toList();
    }

    /** Signs in with resolved access holding {@code authorities}, as enforce does. */
    private static void signInWithAccess(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
                new ResolvedAccessToken(AuthorityUtils.createAuthorityList(authorities)));
    }

    private static User user(String id, String firstName, String lastName) {
        User user = new User();
        user.setId(id);
        user.setFirstName(firstName);
        user.setLastName(lastName);
        return user;
    }

    /** An authentication carrying resolved access, standing in for the enforce tokens. */
    private static final class ResolvedAccessToken extends UsernamePasswordAuthenticationToken implements HasAccess {

        ResolvedAccessToken(Collection<? extends GrantedAuthority> authorities) {
            super("me", null, authorities);
        }

        @Override
        public Access getAccess() {
            return null;
        }
    }
}
