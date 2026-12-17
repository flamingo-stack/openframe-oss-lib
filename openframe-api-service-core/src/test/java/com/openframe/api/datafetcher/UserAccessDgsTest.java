package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DateScalarConfig;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.JsonScalarConfig;
import com.openframe.api.config.LongScalarConfig;
import com.openframe.api.dataloader.RoleDataLoader;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.mapper.GraphQLUserMapper;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.user.InvitationService;
import com.openframe.api.service.user.UserService;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.openframe.api.security.AccessAuthentications.enforce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The employee rows and invitations through the real schemas: the role (one batched lookup per page), the
 * customers, the joined date, and canEdit / canRemove / reason from the grant rules for the caller.
 */
@SpringBootTest(classes = UserAccessDgsTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "dgs.graphql.schema-locations=classpath:schema/shared.graphqls,classpath:schema/user.graphqls,"
                + "classpath:schema/access.graphqls")
class UserAccessDgsTest {

    private static final RoleView TECHNICIAN = RoleView.builder().id("TECHNICIAN").name("Technician").builtIn(true)
            .levels(BuiltInRole.TECHNICIAN.getTemplateLevels()).build();
    private static final RoleView ADMIN = RoleView.builder().id("ADMIN").name("Admin").builtIn(true).locked(true)
            .levels(BuiltInRole.ADMIN.getTemplateLevels()).build();

    @Autowired private DgsQueryExecutor queryExecutor;

    @MockitoBean private UserService userService;
    @MockitoBean private InvitationService invitationService;
    @MockitoBean private UserAccessService userAccessService;
    @MockitoBean private AccessSettingsService accessSettingsService;
    @MockitoBean private RoleService roleService;
    @MockitoBean private RolesFeature rolesFeature;
    @MockitoBean private CustomerScopeService customerScopeService;
    @MockitoBean private UserRepository userRepository;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) private AuditedMethodRunner auditedMethodRunner;

    @BeforeEach
    void page() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.describeRoles(anyCollection())).thenReturn(Map.of("TECHNICIAN", TECHNICIAN, "ADMIN", ADMIN));
        UserResponse me = UserResponse.builder().id("u1").email("me@acme.io").status("ACTIVE")
                .roles(List.of("ADMIN")).createdAt(LocalDateTime.of(2026, 1, 2, 3, 4, 5)).build();
        UserResponse owner = UserResponse.builder().id("u2").email("owner@acme.io").status("ACTIVE")
                .roles(List.of("OWNER", "ADMIN")).build();
        UserResponse technician = UserResponse.builder().id("u3").email("tech@acme.io").status("ACTIVE")
                .roles(List.of()).access(AccessAssignment.builder().roleId("TECHNICIAN")
                        .scope(ScopeAssignment.allCustomers()).build()).build();
        when(userService.queryUsers(isNull(), isNull(), any())).thenReturn(CountedGenericQueryResult.<UserResponse>builder()
                .items(List.of(me, owner, technician)).pageInfo(PageInfo.builder().build()).filteredCount(3).build());
        InvitationResponse invitation = InvitationResponse.builder().id("i1").email("new@acme.io")
                .createdAt(Instant.EPOCH).roles(List.of()).access(AccessAssignment.builder().roleId("TECHNICIAN")
                        .scope(ScopeAssignment.allCustomers()).build()).build();
        when(invitationService.queryInvitations(isNull(), isNull(), any()))
                .thenReturn(CountedGenericQueryResult.<InvitationResponse>builder().items(List.of(invitation))
                        .pageInfo(PageInfo.builder().build()).filteredCount(1).build());
        SecurityContextHolder.getContext().setAuthentication(enforce("u1", BuiltInRole.ADMIN));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void employeeRows_roleCustomersAndWhatTheCallerMayDo() {
        List<Map<String, Object>> rows = queryExecutor.executeAndExtractJsonPath("""
                { users { edges { node { email createdAt role { id name } customers { all items { id } }
                  canEdit canRemove reason } } } }
                """, "data.users.edges[*].node");

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry("email", "me@acme.io").containsEntry("canEdit", false)
                .containsEntry("canRemove", false).containsEntry("reason", "SELF")
                .containsEntry("createdAt", "2026-01-02T03:04:05Z")
                .containsEntry("role", Map.of("id", "ADMIN", "name", "Admin"));
        assertThat(rows.get(1)).containsEntry("reason", "OWNER").containsEntry("canEdit", false);
        assertThat(rows.get(2)).containsEntry("canEdit", true).containsEntry("canRemove", true)
                .containsEntry("reason", null)
                .containsEntry("role", Map.of("id", "TECHNICIAN", "name", "Technician"))
                .containsEntry("customers", Map.of("all", true, "items", List.of()));
        verify(roleService, times(1)).describeRoles(anyCollection());
    }

    @Test
    void invitations_roleAndCustomers() {
        Map<String, Object> invitation = queryExecutor.executeAndExtractJsonPath(
                "{ invitations { edges { node { email role { id } customers { all } } } } }",
                "data.invitations.edges[0].node");

        assertThat(invitation).containsEntry("role", Map.of("id", "TECHNICIAN"))
                .containsEntry("customers", Map.of("all", true));
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class})
    @Import({UserDataFetcher.class, InvitationDataFetcher.class, UserAccessDataFetcher.class, RoleDataLoader.class,
            GraphQLUserMapper.class, GraphQLAccessMapper.class, GrantRules.class, InstantScalarConfig.class,
            DateScalarConfig.class, LongScalarConfig.class, JsonScalarConfig.class})
    static class App {
    }
}
