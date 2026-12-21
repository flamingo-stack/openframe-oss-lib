package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.access.CustomersView;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.user.UserService;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.Area;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static com.openframe.api.security.AccessAuthentications.enforce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A User reached from another area (a script's author, a time entry, an article's author) shows its role and
 * customers only to Users and roles View or to the person themselves.
 */
class UserAccessFieldVisibilityTest {

    private final CustomerScopeService customerScopeService = mock(CustomerScopeService.class);
    private final GraphQLAccessMapper mapper = mock(GraphQLAccessMapper.class);
    private final UserAccessDataFetcher fetcher = new UserAccessDataFetcher(mock(UserAccessService.class),
            mock(UserService.class), mock(AccessSettingsService.class), mock(RoleService.class),
            mock(RolesFeature.class), customerScopeService, mock(GrantRules.class), mapper,
            new AccessCheck(AccessRoleHierarchy.create()));

    private final UserResponse author = UserResponse.builder().id("author-1").roles(List.of())
            .access(AccessAssignment.builder().roleId("ADMIN").scope(ScopeAssignment.allCustomers()).build()).build();

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void scriptsOnlyCaller_seesNoRoleAndNoCustomersOfAnotherPerson() throws Exception {
        signIn("caller-1", Map.of(Area.SCRIPT_LIBRARY, Level.VIEW));

        assertThat(fetcher.userRole(environmentOf(author)).get()).isNull();
        assertThat(fetcher.userCustomers(environmentOf(author))).isEqualTo(new CustomersView(false, List.of()));
        verifyNoInteractions(customerScopeService, mapper);
    }

    @Test
    void usersAndRolesView_seesTheCustomers() {
        signIn("caller-1", Map.of(Area.USERS_AND_ROLES, Level.VIEW));
        CustomersView all = new CustomersView(true, List.of());
        when(mapper.toCustomers(CustomerScope.allCustomers(), List.of())).thenReturn(all);

        assertThat(fetcher.userCustomers(environmentOf(author))).isEqualTo(all);
    }

    @Test
    void thePersonThemselves_seesTheirOwnCustomers() {
        signIn("author-1", Map.of(Area.SCRIPT_LIBRARY, Level.VIEW));
        CustomersView all = new CustomersView(true, List.of());
        when(mapper.toCustomers(CustomerScope.allCustomers(), List.of())).thenReturn(all);

        assertThat(fetcher.userCustomers(environmentOf(author))).isEqualTo(all);
    }

    private static void signIn(String userId, Map<Area, Level> levels) {
        SecurityContextHolder.getContext().setAuthentication(
                enforce(userId, "custom", AccessLevels.of(levels), CustomerScope.allCustomers()));
    }

    private static DgsDataFetchingEnvironment environmentOf(UserResponse user) {
        DgsDataFetchingEnvironment environment = mock(DgsDataFetchingEnvironment.class);
        when(environment.getSource()).thenReturn(user);
        return environment;
    }
}
