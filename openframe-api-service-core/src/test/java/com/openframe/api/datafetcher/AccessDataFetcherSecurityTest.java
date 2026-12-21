package com.openframe.api.datafetcher;

import com.openframe.api.service.user.InvitationService;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.dto.access.AreaLevelInput;
import com.openframe.api.dto.access.CreateRoleInput;
import com.openframe.api.dto.access.DeleteRoleInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.UpdateRoleInput;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.GrantRefusal;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ValidationException;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static com.openframe.api.security.AccessAuthentications.enforce;
import static com.openframe.api.security.AccessAuthentications.modeOff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The roles operations through Spring method security, with authorities exactly as the servlet chain builds
 * them. A token in {@code openframe.access.mode=off} carries only {@code ADMIN}; the access role hierarchy's
 * legacy bridge (ADMIN implies every permission) answers it as an Admin.
 */
@SpringBootTest(classes = AccessDataFetcherSecurityTest.AccessApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AccessDataFetcherSecurityTest {

    private static final RoleView HELPDESK = RoleView.builder().id("helpdesk").name("Helpdesk")
            .levels(AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE))).build();

    @MockitoBean private RoleService roleService;
    @MockitoBean private RolesFeature rolesFeature;
    @MockitoBean private CustomerScopeService customerScopeService;
    @MockitoBean private GraphQLAccessMapper mapper;
    @MockitoBean private AccessSettingsService accessSettingsService;
    @MockitoBean private UserAccessService userAccessService;
    @MockitoBean private InvitationService invitationService;

    @Autowired private AccessDataFetcher fetcher;

    @BeforeEach
    void roles() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);
        when(roleService.listRoles()).thenReturn(List.of(HELPDESK));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readRoles_technician_allowedThroughView() {
        signIn(enforce("u1", BuiltInRole.TECHNICIAN));

        assertThat(catchThrowable(fetcher::roles)).isNull();
        assertThat(catchThrowable(fetcher::accessCatalogue)).isNull();
    }

    @Test
    void readRoles_adminThroughManageImpliesView_allowed() {
        signIn(enforce("u1", BuiltInRole.ADMIN));

        assertThat(catchThrowable(fetcher::roles)).isNull();
    }

    @Test
    void readRoles_noUsersAndRolesLevel_refused() {
        signIn(enforce("u1", "tickets", AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE)),
                CustomerScope.allCustomers()));

        assertThat(catchThrowable(fetcher::roles)).isInstanceOf(AccessDeniedException.class);
        verify(roleService, never()).listRoles();
    }

    @Test
    void modeOffAdminToken_throughTheLegacyBridge_allowed() {
        signIn(modeOff("u1", "ADMIN"));

        assertThat(catchThrowable(fetcher::roles)).isNull();
        assertThat(catchThrowable(() -> fetcher.createRole(createInput(Area.DEVICES, Level.MANAGE)))).isNull();
    }

    @Test
    void modeOffTokenWithoutRoles_refused() {
        signIn(modeOff("u1"));

        assertThat(catchThrowable(fetcher::roles)).isInstanceOf(AccessDeniedException.class);
        assertThat(catchThrowable(() -> fetcher.createRole(createInput(Area.DEVICES, Level.VIEW))))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void createRole_admin_allowed() {
        signIn(enforce("u1", BuiltInRole.ADMIN));

        assertThat(catchThrowable(() -> fetcher.createRole(createInput(Area.DEVICES, Level.MANAGE)))).isNull();
        verify(roleService).createRole(any());
    }

    @Test
    void createRole_technicianWithViewOnly_refused() {
        signIn(enforce("u1", BuiltInRole.TECHNICIAN));

        assertThat(catchThrowable(() -> fetcher.createRole(createInput(Area.TICKETS, Level.VIEW))))
                .isInstanceOf(AccessDeniedException.class);
        verify(roleService, never()).createRole(any());
    }

    @Test
    void createRole_levelAboveTheManager_refusedByTheGrantRules() {
        signIn(enforce("u1", "manager", AccessLevels.of(Map.of(
                Area.USERS_AND_ROLES, Level.MANAGE, Area.DEVICES, Level.VIEW)), CustomerScope.allCustomers()));

        Throwable refused = catchThrowable(() -> fetcher.createRole(createInput(Area.DEVICES, Level.MANAGE)));

        assertThat(refused).isInstanceOf(GrantNotAllowedException.class);
        assertThat(((GrantNotAllowedException) refused).getRefusal()).isEqualTo(GrantRefusal.ROLE_ABOVE_YOURS);
        verify(roleService, never()).createRole(any());
    }

    @Test
    void createRole_levelWithinTheManager_allowed() {
        signIn(enforce("u1", "manager", AccessLevels.of(Map.of(
                Area.USERS_AND_ROLES, Level.MANAGE, Area.DEVICES, Level.VIEW)), CustomerScope.allCustomers()));

        assertThat(catchThrowable(() -> fetcher.createRole(createInput(Area.DEVICES, Level.VIEW)))).isNull();
    }

    @Test
    void createRole_malformedLevels_validationErrorFromTheResolverNotAnAuthorizationFailure() {
        signIn(enforce("u1", "manager", AccessLevels.of(Map.of(
                Area.USERS_AND_ROLES, Level.MANAGE, Area.DEVICES, Level.VIEW)), CustomerScope.allCustomers()));
        CreateRoleInput twice = CreateRoleInput.builder().name("Role")
                .levels(List.of(level(Area.DEVICES, Level.VIEW), level(Area.DEVICES, Level.VIEW))).build();

        Throwable thrown = catchThrowable(() -> fetcher.createRole(twice));

        assertThat(thrown).isInstanceOf(ValidationException.class).hasMessageContaining("listed twice");
        verify(roleService, never()).createRole(any());
    }

    @Test
    void updateRole_malformedLevels_validationErrorFromTheResolverNotAnAuthorizationFailure() {
        // the stored Helpdesk role (Tickets Manage) is within the caller's own levels
        signIn(enforce("u1", "manager", AccessLevels.of(Map.of(Area.USERS_AND_ROLES, Level.MANAGE,
                Area.TICKETS, Level.MANAGE, Area.DEVICES, Level.VIEW)), CustomerScope.allCustomers()));
        UpdateRoleInput twice = UpdateRoleInput.builder().id("helpdesk").version(1L)
                .levels(List.of(level(Area.DEVICES, Level.VIEW), level(Area.DEVICES, Level.VIEW))).build();

        Throwable thrown = catchThrowable(() -> fetcher.updateRole(twice));

        assertThat(thrown).isInstanceOf(ValidationException.class).hasMessageContaining("listed twice");
        assertThat(((ValidationException) thrown).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        verify(roleService, never()).updateRole(any());
    }

    @Test
    void updateAndDeleteRole_admin_allowed() {
        signIn(enforce("u1", BuiltInRole.ADMIN));
        UpdateRoleInput update = UpdateRoleInput.builder().id("helpdesk").version(1L)
                .levels(List.of(level(Area.TICKETS, Level.VIEW))).build();

        assertThat(catchThrowable(() -> fetcher.updateRole(update))).isNull();
        assertThat(catchThrowable(() -> fetcher.deleteRole(new DeleteRoleInput("helpdesk")))).isNull();
        verify(roleService).deleteRole("helpdesk");
    }

    @Test
    void deleteRole_readOnly_refused() {
        signIn(enforce("u1", BuiltInRole.READ_ONLY));

        assertThat(catchThrowable(() -> fetcher.deleteRole(new DeleteRoleInput("helpdesk"))))
                .isInstanceOf(AccessDeniedException.class);
        verify(roleService, never()).deleteRole(anyString());
    }

    @Test
    void grantableRoles_apiKeyHolderWithoutUsersAndRoles_allowed() {
        signIn(enforce("u1", "keys", AccessLevels.of(Map.of(
                Area.API_KEYS, Level.VIEW, Area.TICKETS, Level.MANAGE)), CustomerScope.allCustomers()));

        assertThat(fetcher.grantableRoles()).extracting(RoleView::id).containsExactly("helpdesk");
    }

    @Test
    void grantableRoles_readOnly_refused() {
        signIn(enforce("u1", BuiltInRole.READ_ONLY));

        assertThat(catchThrowable(fetcher::grantableRoles)).isInstanceOf(AccessDeniedException.class);
    }

    private static CreateRoleInput createInput(Area area, Level level) {
        return CreateRoleInput.builder().name("Role").levels(List.of(level(area, level))).build();
    }

    private static AreaLevelInput level(Area area, Level level) {
        return AreaLevelInput.builder().area(area).level(level).build();
    }

    private static void signIn(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    /** The fetcher, the grant rules and the access role hierarchy, with method security on. */
    @SpringBootConfiguration
    @EnableMethodSecurity
    @Import({AccessDataFetcher.class, GrantRules.class, AccessSecurityConfiguration.class})
    static class AccessApp {
    }
}
